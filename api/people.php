<?php
// POST {names: ["Ryan Gosling", …]} → {ok, photos: {name: url}}: actors' photos when the film's own details
// gave names only (the provider's info). TMDB when its key is set (Settings → Integrations), else Wikipedia,
// keeping only pages about people of film or TV. Fixed hosts only; every name is cached for 30 days.
require __DIR__ . '/lib.php';
cors();
header('Content-Type: application/json; charset=utf-8');
$b = body();
$names = [];
foreach (array_slice((array)($b['names'] ?? []), 0, 16) as $n) {
  $n = trim(preg_replace('/\s+/u', ' ', (string)$n));
  if ($n === '' || mb_strlen($n) > 60 || preg_match('#[/\\\\<>:?&=]#', $n)) continue;
  $names[$n] = true;
}
$names = array_keys($names);
if (!$names) json_out(['ok' => true, 'photos' => (object)[]]);
$key = (string)cfg()['tmdb_key'];

$fetch = function (string $url, array $headers = []) {
  $ch = curl_init($url);
  curl_setopt_array($ch, [CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 6, CURLOPT_CONNECTTIMEOUT => 4, CURLOPT_FOLLOWLOCATION => false,
    CURLOPT_PROTOCOLS => CURLPROTO_HTTPS, CURLOPT_USERAGENT => 'VioraPlayer/1.0 (cast photos)',
    CURLOPT_HTTPHEADER => array_merge(['Accept: application/json'], $headers)]);
  $r = json_decode((string)curl_exec($ch), true);
  $code = (int)curl_getinfo($ch, CURLINFO_HTTP_CODE);
  curl_close($ch);
  if (is_array($r)) return $r;
  return $code === 404 ? [] : null; // a page that does not exist is an answer; no connection is not
};
$tmdb = function (string $n) use ($key, $fetch) {
  $qs = ['query' => $n, 'include_adult' => 'false'];
  $h = [];
  if (strlen($key) > 40) $h[] = 'Authorization: Bearer ' . $key; else $qs['api_key'] = $key;
  $r = $fetch('https://api.themoviedb.org/3/search/person?' . http_build_query($qs), $h);
  if ($r === null) return null;
  foreach ((array)($r['results'] ?? []) as $p)
    if (!empty($p['profile_path']) && in_array($p['known_for_department'] ?? '', ['Acting', 'Directing', 'Writing', 'Production'], true))
      return 'https://image.tmdb.org/t/p/w185' . $p['profile_path'];
  return '';
};
$wiki = function (string $n) use ($fetch) {
  $ar = preg_match('/\p{Arabic}/u', $n);
  $r = $fetch('https://' . ($ar ? 'ar' : 'en') . '.wikipedia.org/api/rest_v1/page/summary/' . rawurlencode(str_replace(' ', '_', $n)) . '?redirect=true');
  if ($r === null) return null; // no answer: not kept, asked again later
  if (($r['type'] ?? '') !== 'standard') return '';
  $d = mb_strtolower((string)($r['description'] ?? '') . ' ' . mb_substr((string)($r['extract'] ?? ''), 0, 200));
  if (!preg_match('/actor|actress|director|filmmaker|comedian|screenwriter|television|film|ممثل|ممثلة|مخرج|فنان|فنانة/u', $d)) return '';
  $src = (string)($r['thumbnail']['source'] ?? '');
  return preg_match('#^https://upload\.wikimedia\.org/#', $src) ? $src : '';
};

$out = [];
$asked = 0;
foreach ($names as $n) {
  $ck = sha1('person|' . ($key !== '' ? 't' : 'w') . '|' . mb_strtolower($n));
  $hit = q('SELECT v FROM tmdb_cache WHERE k=? AND at>?', [$ck, time() - 30 * 86400])->fetchColumn();
  if ($hit !== false) { if ($hit !== '') $out[$n] = $hit; continue; }
  if ($asked === 0 && !rate_ok('people:' . client_ip(), 120, 3600)) break;
  if (++$asked > 12) break;
  $u = $key !== '' ? $tmdb($n) : '';
  if ($u === '' || $u === null) { $w = $wiki($n); $u = $w ?? $u; }
  if ($u === null) continue;
  q('INSERT OR REPLACE INTO tmdb_cache(k,v,at) VALUES(?,?,?)', [$ck, $u, time()]);
  if ($u !== '') $out[$n] = $u;
}
header('Cache-Control: public, max-age=86400');
json_out(['ok' => true, 'photos' => (object)$out]);
