<?php
// POST {token, device_id, action: list|info|live|vod, id?} → the series of the device's own Xtream line, read from the provider's
// API (player_api.php): many providers leave the series out of the M3U. "list" = every show and its category
// (kept 6 hours), "info" = the seasons and episodes of one show (kept 1 hour). Only the device's own line is asked.
require __DIR__ . '/lib.php';
cors();
$b = body();
$d = device_by_token((string)($b['token'] ?? ''), strtoupper((string)($b['device_id'] ?? '')));
if (!$d) fail('signed_out', 401);
[$ok, $err, $d, $code] = access_state($d);
if (!$ok) fail($err, 403);
$xp = xt_parts(playlist_url($d, $code));
if (!$xp) fail('not_xtream', 404);
[$base, $user, $pass] = $xp;
$action = (string)($b['action'] ?? 'list');
$id = (int)($b['id'] ?? 0);
if ($action === 'info' && $id <= 0) fail('bad_id');
if (!in_array($action, ['list', 'info', 'live', 'vod'], true)) fail('bad_action');
if (!rate_ok('xser:' . $d['id'], 600, 3600)) fail('rate_limited', 429);
@set_time_limit(180);

$dir = dirname(DB_PATH) . '/pl';
if (!is_dir($dir)) @mkdir($dir, 0700, true);
$key = $dir . '/xs-' . sha1($base . '|' . $user . '|' . $action . '|' . $id) . '.json';
$ttl = $action === 'list' ? 21600 : ($action === 'info' ? 3600 : 120); // live and vod are asked again by the refresh button
$get = function (string $act, array $extra = []) use ($base, $user, $pass) {
  $c = curl_init($base . '/player_api.php?' . http_build_query(['username' => $user, 'password' => $pass, 'action' => $act] + $extra));
  curl_setopt_array($c, [CURLOPT_RETURNTRANSFER => true, CURLOPT_FOLLOWLOCATION => true, CURLOPT_MAXREDIRS => 5, CURLOPT_CONNECTTIMEOUT => 10, CURLOPT_TIMEOUT => 120,
    CURLOPT_USERAGENT => IPTV_UA, CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS, CURLOPT_REDIR_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS, CURLOPT_ENCODING => '']);
  $r = curl_exec($c); $st = (int)curl_getinfo($c, CURLINFO_RESPONSE_CODE); curl_close($c);
  $j = $r !== false && $st < 400 ? json_decode((string)$r, true) : null;
  return is_array($j) ? $j : null;
};
if (!is_file($key) || filemtime($key) < time() - $ttl) {
  if ($action === 'list') {
    $list = $get('get_series');
    if ($list === null) fail('upstream', 502);
    $data = ['cats' => $get('get_series_categories') ?: [], 'list' => $list];
  } elseif ($action === 'live' || $action === 'vod') {
    // one section only (the refresh button of Live TV or Movies)
    $list = $get($action === 'live' ? 'get_live_streams' : 'get_vod_streams');
    if ($list === null) fail('upstream', 502);
    $data = ['cats' => $get($action === 'live' ? 'get_live_categories' : 'get_vod_categories') ?: [], 'list' => $list];
  } else {
    $data = $get('get_series_info', ['series_id' => $id]);
    if ($data === null) fail('upstream', 502);
  }
  file_put_contents($key, json_encode($data, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES));
}
while (ob_get_level()) ob_end_clean();
header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');
// the line's address goes with it: the app builds the episode links from it, as it already plays this line's channels
echo '{"ok":true,"base":' . json_encode($base) . ',"u":' . json_encode($user) . ',"p":' . json_encode($pass) . ',"data":' . file_get_contents($key) . '}';
