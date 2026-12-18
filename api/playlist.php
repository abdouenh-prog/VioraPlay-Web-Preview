<?php
// POST {token, device_id} → the device's M3U, fetched by the server so the
// app never sees the source link and the provider's CORS rules don't matter.
require __DIR__ . '/lib.php';
cors();
$b = body();
$d = device_by_token((string)($b['token'] ?? ''), strtoupper((string)($b['device_id'] ?? '')));
if (!$d) fail('signed_out', 401);
[$ok, $err, $d, $code] = access_state($d);
if (!$ok) fail($err, 403);
q('UPDATE devices SET last_seen=?, ip=? WHERE id=?', [time(), client_ip(), $d['id']]);
if (!rate_ok('pl:' . $d['id'], 30, 3600)) fail('rate_limited', 429);
$url = playlist_url($d, $code);
if (!preg_match('#^https?://#i', $url)) fail('no_playlist', 404);

header('Content-Type: audio/x-mpegurl; charset=utf-8');
header('Cache-Control: no-store');
$started = false;
$ch = curl_init($url);
curl_setopt_array($ch, [
  CURLOPT_FOLLOWLOCATION => true, CURLOPT_MAXREDIRS => 5, CURLOPT_CONNECTTIMEOUT => 10, CURLOPT_TIMEOUT => 120,
  CURLOPT_USERAGENT => 'VioraPlay/3.0', CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS,
  CURLOPT_REDIR_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS, CURLOPT_ENCODING => '',
  CURLOPT_WRITEFUNCTION => function ($ch, $chunk) use (&$started) {
    $status = curl_getinfo($ch, CURLINFO_RESPONSE_CODE);
    if ($status >= 400) return 0;
    $started = true; echo $chunk; flush(); return strlen($chunk);
  },
]);
curl_exec($ch);
$status = curl_getinfo($ch, CURLINFO_RESPONSE_CODE);
curl_close($ch);
if (!$started) { header_remove('Content-Type'); fail('upstream', 502); }
