<?php
// GET ?u=<image url>&s=<signature> → an http picture (channel logo, poster) served through this https site,
// because browsers refuse http pictures on a secure page. Only links signed by this server are served,
// only public hosts are fetched, and only real raster images (checked by their bytes) are passed on.
require __DIR__ . '/lib.php';
$u = (string)($_GET['u'] ?? '');
$s = (string)($_GET['s'] ?? '');
$nope = function () { http_response_code(404); header('Cache-Control: public, max-age=86400'); exit; };
if (!preg_match('#^https?://#i', $u) || strlen($u) > 1000 || !hash_equals(img_sig($u), $s)) $nope();

$dir = dirname(DB_PATH) . '/img';
if (!is_dir($dir)) @mkdir($dir, 0770, true);
$file = $dir . '/' . sha1($u);
$send = function (string $ct, string $body) {
  header('Content-Type: ' . $ct);
  header('Cache-Control: public, max-age=604800');
  header('X-Content-Type-Options: nosniff');
  header('Content-Security-Policy: default-src \'none\'');
  echo $body;
  exit;
};
if (is_file($file) && filemtime($file) > time() - 7 * 86400) {
  $d = @file_get_contents($file);
  if ($d !== false && strpos($d, "\n") !== false) { [$ct, $body] = explode("\n", $d, 2); $send($ct, $body); }
}

$p = parse_url($u);
$host = strtolower((string)($p['host'] ?? ''));
$port = (int)($p['port'] ?? (strtolower((string)$p['scheme']) === 'https' ? 443 : 80));
$ip = filter_var($host, FILTER_VALIDATE_IP) ? $host : gethostbyname($host);
if (!filter_var($ip, FILTER_VALIDATE_IP, FILTER_FLAG_NO_PRIV_RANGE | FILTER_FLAG_NO_RES_RANGE)) $nope();

$body = ''; $big = false;
$ch = curl_init($u);
curl_setopt_array($ch, [
  CURLOPT_RESOLVE => ["$host:$port:$ip"], CURLOPT_FOLLOWLOCATION => false, CURLOPT_TIMEOUT => 8, CURLOPT_CONNECTTIMEOUT => 4,
  CURLOPT_USERAGENT => 'Mozilla/5.0 (VioraPlay)', CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS,
  CURLOPT_WRITEFUNCTION => function ($ch, $c) use (&$body, &$big) { $body .= $c; if (strlen($body) > 4194304) { $big = true; return 0; } return strlen($c); },
]);
curl_exec($ch);
$code = curl_getinfo($ch, CURLINFO_RESPONSE_CODE);
curl_close($ch);
$info = $big || $code !== 200 ? false : @getimagesizefromstring($body);
if (!$info || !preg_match('#^image/(png|jpeg|gif|webp|bmp|x-ms-bmp|vnd\.microsoft\.icon|avif)$#', (string)$info['mime'])) $nope();
@file_put_contents($file, $info['mime'] . "\n" . $body);
if (mt_rand(1, 300) === 1) foreach (glob($dir . '/*') ?: [] as $old) if (filemtime($old) < time() - 30 * 86400) @unlink($old);
$send($info['mime'], $body);
