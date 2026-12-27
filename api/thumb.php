<?php
// GET ?u=<picture url>&w=<width>&d=<device id>&k=<key> → the picture made small (channel logo, poster), for
// the app on weak TV boxes: less to download and to decode. Only activated devices (their daily key from
// check.php), only public hosts, only raster images. Kept on disk for a week.
require __DIR__ . '/lib.php';
$u = (string)($_GET['u'] ?? '');
$w = max(64, min(480, (int)($_GET['w'] ?? 240)));
$w = (int)(ceil($w / 64) * 64); // a few sizes only: more pictures shared in the store
$dev = strtoupper((string)($_GET['d'] ?? ''));
$nope = function () { http_response_code(404); header('Cache-Control: public, max-age=3600'); exit; };
if (!preg_match('#^https?://#i', $u) || strlen($u) > 1000 || !valid_device_id($dev) || !thumb_key_ok($dev, (string)($_GET['k'] ?? ''))) $nope();
if (!function_exists('imagecreatefromstring')) $nope(); // no GD on this hosting: the app loads the original

$dir = dirname(DB_PATH) . '/img';
if (!is_dir($dir)) @mkdir($dir, 0770, true);
$file = $dir . '/t' . $w . '_' . sha1($u);
$send = function (string $ct, string $body) {
  header('Content-Type: ' . $ct);
  header('Cache-Control: public, max-age=604800');
  header('X-Content-Type-Options: nosniff');
  echo $body;
  exit;
};
if (is_file($file) && filemtime($file) > time() - 7 * 86400) {
  $d = @file_get_contents($file);
  if ($d === "-") $nope(); // known bad
  if ($d !== false && strpos($d, "\n") !== false) { [$ct, $body] = explode("\n", $d, 2); $send($ct, $body); }
}
$img = fetch_image($u);
if (!$img) { @file_put_contents($file, "-"); $nope(); }
[$mime, $body, $iw, $ih] = $img;
if ($iw <= 0 || $ih <= 0 || $iw * $ih > 16000000) $nope();
if ($iw <= $w && strlen($body) < 120000) { @file_put_contents($file, $mime . "\n" . $body); $send($mime, $body); } // already small
$src = @imagecreatefromstring($body);
if (!$src) $nope();
$nw = min($w, $iw); $nh = max(1, (int)round($ih * $nw / $iw));
$dst = imagecreatetruecolor($nw, $nh);
$alpha = in_array($mime, ['image/png', 'image/gif', 'image/webp'], true);
if ($alpha) { imagealphablending($dst, false); imagesavealpha($dst, true); imagefill($dst, 0, 0, imagecolorallocatealpha($dst, 0, 0, 0, 127)); }
imagecopyresampled($dst, $src, 0, 0, 0, 0, $nw, $nh, $iw, $ih);
imagedestroy($src);
ob_start();
if (function_exists('imagewebp')) { imagewebp($dst, null, 78); $ct = 'image/webp'; }
elseif ($alpha) { imagepng($dst, null, 8); $ct = 'image/png'; }
else { imagejpeg($dst, null, 80); $ct = 'image/jpeg'; }
$out = (string)ob_get_clean();
imagedestroy($dst);
if ($out === '') $nope();
@file_put_contents($file, $ct . "\n" . $out);
$send($ct, $out);
