<?php
// The Android app for the download page and for in-app updates.
// GET ?info=1 → {available, ver, size, at, notes, name};  GET → the APK file.
require __DIR__ . '/lib.php';
cors();
$c = cfg(); $f = apk_path();
$has = $c['apk_ver'] !== '' && is_file($f);
if (isset($_GET['info'])) {
  header('Cache-Control: no-store');
  json_out(['ok' => true, 'available' => $has, 'ver' => $has ? $c['apk_ver'] : '', 'size' => $has ? filesize($f) : 0,
    'at' => (int)setting('apk_at', '0'), 'notes' => $has ? $c['apk_notes'] : '', 'name' => $c['app_name']]);
}
if (!$has) { http_response_code(404); header('Content-Type: text/plain'); exit('The app is not available yet.'); }
if (rate_ok('apkdl:' . client_ip(), 20, 3600)) setting_set('apk_dl', (string)((int)setting('apk_dl', '0') + 1));
$name = (preg_replace('/[^A-Za-z0-9]/', '', $c['app_name']) ?: 'VioraPlay') . '-' . preg_replace('/[^0-9.]/', '', $c['apk_ver']) . '.apk';
header('Content-Type: application/vnd.android.package-archive');
header('Content-Disposition: attachment; filename="' . $name . '"');
header('Content-Length: ' . filesize($f));
header('Cache-Control: no-cache');
readfile($f);
