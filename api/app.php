<?php
// The Android app uploaded in the panel, for the download page (/download).
// Two files: k=tv (every TV and TV box, older phones) and k=phone (64-bit phones; the TV file when there is none).
// GET ?info=1 → {available, ver, size, at, name, phone:{available, ver, size}};  GET [?k=phone] → the APK file.
require __DIR__ . '/lib.php';
cors();
$c = cfg();
$one = function (string $k): array { $f = apk_path($k); $v = apk_ver($k); return $v !== '' && is_file($f) ? ['available' => true, 'ver' => $v, 'size' => filesize($f), 'f' => $f] : ['available' => false, 'ver' => '', 'size' => 0, 'f' => '']; };
$tv = $one('tv'); $ph = $one('phone');
if (isset($_GET['info'])) {
  header('Cache-Control: no-store');
  json_out(['ok' => true, 'available' => $tv['available'], 'ver' => $tv['ver'], 'size' => $tv['size'], 'at' => (int)setting('apk_at', '0'), 'name' => $c['app_name'],
    'phone' => ['available' => $ph['available'], 'ver' => $ph['ver'], 'size' => $ph['size']]]);
}
$k = ($_GET['k'] ?? '') === 'phone' && $ph['available'] ? 'phone' : 'tv';
$x = $k === 'phone' ? $ph : $tv;
if (!$x['available']) { http_response_code(404); header('Content-Type: text/plain'); exit('The app is not available yet.'); }
$dl = $k === 'phone' ? 'apk_dl_phone' : 'apk_dl';
if (rate_ok('apkdl:' . client_ip(), 20, 3600)) setting_set($dl, (string)((int)setting($dl, '0') + 1));
$name = (preg_replace('/[^A-Za-z0-9]/', '', $c['app_name']) ?: 'VioraPlayer') . ($k === 'phone' ? '-Phone-' : '-TV-') . preg_replace('/[^0-9.]/', '', $x['ver']) . '.apk';
header('Content-Type: application/vnd.android.package-archive');
header('Content-Disposition: attachment; filename="' . $name . '"');
header('Content-Length: ' . $x['size']);
header('Cache-Control: no-cache');
readfile($x['f']);
