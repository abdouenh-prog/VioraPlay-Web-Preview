<?php
// POST {token, device_id, url} → what is on a live channel now and next, from the IPTV provider's guide
// (Xtream "get_short_epg"). Only the server of the device's own line is asked; answers are kept 15 minutes.
require __DIR__ . '/lib.php';
cors();
$b = body();
$d = device_by_token((string)($b['token'] ?? ''), strtoupper((string)($b['device_id'] ?? '')));
if (!$d) fail('signed_out', 401);
[$ok, $err, $d, $code] = access_state($d);
if (!$ok) fail($err, 403);
$u = (string)($b['url'] ?? '');
// http://host:port/user/pass/123(.ts) or http://host:port/live/user/pass/123.ts
if (!preg_match('#^(https?://([^/:]+)(?::\d+)?)/(?:live/)?([^/]+)/([^/]+)/(\d+)(?:\.\w{2,4})?(?:\?.*)?$#i', $u, $m)) fail('no_epg', 404);
[, $base, $host, $user, $pass, $id] = $m;
if (in_array(strtolower($user), ['movie', 'series'], true)) fail('no_epg', 404);
$line = parse_url(playlist_url($d, $code));
if (strtolower((string)($line['host'] ?? '')) !== strtolower($host)) fail('no_epg', 404);

header('Content-Type: application/json; charset=utf-8');
$ck = sha1('epg|' . strtolower($host) . '|' . $id);
$hit = q('SELECT v FROM tmdb_cache WHERE k=? AND at>?', [$ck, time() - 900])->fetchColumn();
if ($hit !== false) { echo $hit; exit; }
if (!rate_ok('epg:' . $d['id'], 600, 3600)) fail('rate_limited', 429);

$ch = curl_init($base . '/player_api.php?' . http_build_query(['username' => rawurldecode($user), 'password' => rawurldecode($pass), 'action' => 'get_short_epg', 'stream_id' => $id, 'limit' => 4]));
curl_setopt_array($ch, [CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 6, CURLOPT_CONNECTTIMEOUT => 4, CURLOPT_FOLLOWLOCATION => false,
  CURLOPT_USERAGENT => IPTV_UA, CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS]);
if (is_customer_code($code) && !guard_curl($ch, $base . '/')) fail('upstream', 502);
$r = json_decode((string)curl_exec($ch), true);
curl_close($ch);
$dec = function ($s) { $s = (string)$s; $x = base64_decode($s, true); return trim($x !== false && mb_check_encoding($x, 'UTF-8') ? $x : $s); };
$list = [];
foreach ((array)($r['epg_listings'] ?? []) as $e) {
  $start = (int)($e['start_timestamp'] ?? strtotime((string)($e['start'] ?? '')));
  $stop = (int)($e['stop_timestamp'] ?? strtotime((string)($e['end'] ?? $e['stop'] ?? '')));
  if (!$start || !$stop || $stop < time()) continue;
  $list[] = ['title' => mb_substr($dec($e['title'] ?? ''), 0, 120), 'desc' => mb_substr($dec($e['description'] ?? ''), 0, 400), 'start' => $start, 'stop' => $stop];
}
$out = json_encode(['ok' => true, 'items' => array_slice($list, 0, 3)], JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
q('INSERT OR REPLACE INTO tmdb_cache(k,v,at) VALUES(?,?,?)', [$ck, $out, time()]);
echo $out;
