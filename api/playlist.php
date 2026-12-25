<?php
// POST {token, device_id, app?} → the device's M3U, fetched by the server so the
// app never sees the source link and the provider's CORS rules don't matter.
// The server downloads the whole list first (fast, datacenter to datacenter), then sends it
// gzip-compressed (an M3U shrinks about 8×) with its real size, so the app can show a true percentage.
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
// The Android app may load http logos itself; the https site needs them relayed.
$fix = !empty($b['app']) ? false : request_https();

@set_time_limit(300);
$dir = dirname(DB_PATH) . '/pl';
if (!is_dir($dir)) @mkdir($dir, 0700, true);
foreach ((array)glob($dir . '/*') as $f) if (is_file($f) && filemtime($f) < time() - 3600) @unlink($f);
// A list fetched in the last 10 minutes is sent again at once (a retry, or several phones on one line).
$key = $dir . '/' . sha1($url . '|' . ($fix ? 1 : 0)) . '.gz';
$meta = $key . '.len';

if (!is_file($key) || filemtime($key) < time() - 600 || !is_file($meta)) {
  $raw = tempnam($dir, 'r');
  $fh = fopen($raw, 'wb');
  $ch = curl_init($url);
  curl_setopt_array($ch, [
    CURLOPT_FOLLOWLOCATION => true, CURLOPT_MAXREDIRS => 5, CURLOPT_CONNECTTIMEOUT => 10, CURLOPT_TIMEOUT => 240,
    CURLOPT_USERAGENT => IPTV_UA, CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS,
    CURLOPT_REDIR_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS, CURLOPT_ENCODING => '', CURLOPT_FILE => $fh,
  ]);
  $okc = curl_exec($ch);
  $status = (int)curl_getinfo($ch, CURLINFO_RESPONSE_CODE);
  curl_close($ch);
  fclose($fh);
  $head = (string)@file_get_contents($raw, false, null, 0, 4096);
  if (!$okc || $status >= 400 || filesize($raw) < 8 || (stripos($head, '#EXTM3U') === false && stripos($head, '#EXTINF') === false)) {
    // the M3U download refused: try the Xtream API, then let the app download it from the phone
    $alt = ''; $xp = xt_parts($url);
    if ($xp) $alt = xt_api_m3u($xp[0], $xp[1], $xp[2], function ($u) {
      $c = curl_init($u);
      curl_setopt_array($c, [CURLOPT_RETURNTRANSFER => true, CURLOPT_FOLLOWLOCATION => true, CURLOPT_MAXREDIRS => 5, CURLOPT_CONNECTTIMEOUT => 10, CURLOPT_TIMEOUT => 180,
        CURLOPT_USERAGENT => IPTV_UA, CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS, CURLOPT_REDIR_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS, CURLOPT_ENCODING => '']);
      $r = curl_exec($c); $st = (int)curl_getinfo($c, CURLINFO_RESPONSE_CODE); curl_close($c);
      return $r !== false && $st < 400 ? (string)$r : '';
    });
    if ($alt === '') {
      @unlink($raw);
      // the Android app (2.4+) can fetch it itself, from the customer's own connection
      if (!empty($b['app']) && !empty($b['nf'])) json_out(['ok' => false, 'error' => 'upstream', 'src' => $url], 502);
      fail('upstream', 502);
    }
    file_put_contents($raw, $alt); unset($alt);
  }
  // line by line into a gzip file: memory stays small even for a 100 MB list
  $tmp = $key . '.tmp' . getmypid();
  $in = fopen($raw, 'rb'); $gz = gzopen($tmp, 'wb6'); $len = 0;
  while (($line = fgets($in)) !== false) {
    if ($fix && stripos($line, 'tvg-logo="http://') !== false) $line = m3u_fix_logos($line);
    $len += strlen($line); gzwrite($gz, $line);
  }
  fclose($in); gzclose($gz); @unlink($raw);
  rename($tmp, $key);
  file_put_contents($meta, (string)$len);
}

$len = (int)@file_get_contents($meta);
while (ob_get_level()) ob_end_clean();
header('Content-Type: audio/x-mpegurl; charset=utf-8');
header('Cache-Control: no-store');
header('X-Raw-Length: ' . $len);
header('Access-Control-Expose-Headers: X-Raw-Length');
$ae = (string)($_SERVER['HTTP_ACCEPT_ENCODING'] ?? '');
if (stripos($ae, 'gzip') !== false) {
  if (function_exists('apache_setenv')) @apache_setenv('no-gzip', '1');
  @ini_set('zlib.output_compression', '0');
  header('Content-Encoding: gzip');
  header('Content-Length: ' . filesize($key));
  readfile($key);
} else {
  readgzfile($key);
}
