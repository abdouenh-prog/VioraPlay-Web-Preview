<?php
// POST {token, device_id, url} → a movie's story, cast, director, genre and trailer from the IPTV provider itself
// (Xtream "get_vod_info"), used when TMDB has nothing. Only the server of the device's own line is asked.
require __DIR__ . '/lib.php';
cors();
$b = body();
$d = device_by_token((string)($b['token'] ?? ''), strtoupper((string)($b['device_id'] ?? '')));
if (!$d) fail('signed_out', 401);
[$ok, $err, $d, $code] = access_state($d);
if (!$ok) fail($err, 403);
$u = (string)($b['url'] ?? '');
if (!preg_match('#^(https?://([^/:]+)(?::\d+)?)/movie/([^/]+)/([^/]+)/(\d+)\.\w{2,4}(?:\?.*)?$#i', $u, $m)) fail('not_xtream', 404);
[, $base, $host, $user, $pass, $id] = $m;
$line = parse_url(playlist_url($d, $code));
if (strtolower((string)($line['host'] ?? '')) !== strtolower($host)) fail('not_xtream', 404);

header('Content-Type: application/json; charset=utf-8');
$ck = sha1('xt|' . strtolower($host) . '|' . $id);
$hit = q('SELECT v FROM tmdb_cache WHERE k=? AND at>?', [$ck, time() - 30 * 86400])->fetchColumn();
if ($hit !== false) { echo $hit; exit; }
if (!rate_ok('xinfo:' . $d['id'], 200, 3600)) fail('rate_limited', 429);

$ch = curl_init($base . '/player_api.php?' . http_build_query(['username' => rawurldecode($user), 'password' => rawurldecode($pass), 'action' => 'get_vod_info', 'vod_id' => $id]));
curl_setopt_array($ch, [CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 8, CURLOPT_CONNECTTIMEOUT => 4, CURLOPT_FOLLOWLOCATION => false,
  CURLOPT_USERAGENT => IPTV_UA, CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS]);
if (is_customer_code($code) && !guard_curl($ch, $base . '/')) fail('upstream', 502);
$r = json_decode((string)curl_exec($ch), true);
curl_close($ch);
$i = is_array($r) && is_array($r['info'] ?? null) ? $r['info'] : null;
if (!$i) { echo json_encode(['ok' => true, 'found' => false]); exit; }
$s = function ($k) use ($i) { return trim((string)(is_scalar($i[$k] ?? null) ? $i[$k] : '')); };
$names = function (string $v) { return array_values(array_filter(array_map('trim', preg_split('/\s*[,،]\s*/u', $v)), 'strlen')); };
$people = function (array $l) { return array_map(function ($n) { return ['name' => mb_substr($n, 0, 60), 'role' => '', 'photo' => '']; }, $l); };
$back = $i['backdrop_path'] ?? '';
if (is_array($back)) $back = $back[0] ?? '';
$yt = $s('youtube_trailer');
$out = json_encode(['ok' => true, 'found' => true, 'title' => $s('name'), 'overview' => $s('plot') ?: $s('description'),
  'rating' => round((float)$s('rating'), 1), 'year' => substr($s('releasedate') ?: $s('release_date'), 0, 4),
  'genres' => array_slice($names($s('genre')), 0, 4), 'runtime' => (int)round(((int)$s('duration_secs')) / 60),
  'cast' => array_slice($people($names($s('cast') ?: $s('actors'))), 0, 15), 'director' => array_slice($people($names($s('director'))), 0, 3),
  'trailer' => preg_match('/^[\w-]{6,20}$/', $yt) ? $yt : '',
  'poster' => preg_match('#^https?://#', $s('movie_image')) ? $s('movie_image') : '', 'backdrop' => preg_match('#^https?://#', (string)$back) ? (string)$back : ''],
  JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
q('INSERT OR REPLACE INTO tmdb_cache(k,v,at) VALUES(?,?,?)', [$ck, $out, time()]);
echo $out;
