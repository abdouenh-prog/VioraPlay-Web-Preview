<?php
// POST {token, device_id, version} → is this device still allowed to watch? Also the app's settings
// (name, links, ads, notifications). Without a token (demo users) only the settings are returned.
require __DIR__ . '/lib.php';
cors();
$b = body();
$token = (string)($b['token'] ?? '');
$devId = strtoupper((string)($b['device_id'] ?? ''));
$ver = mb_substr(trim((string)($b['version'] ?? '')), 0, 20);
if ($token === '') {
  if (!rate_ok('cfg:' . client_ip(), 120, 3600)) fail('rate_limited', 429);
  json_out(['ok' => true, 'guest' => true, 'config' => app_config(null, null)]);
}
$d = device_by_token($token, $devId);
if (!$d) fail('signed_out', 401);
[$ok, $err, $d, $code] = access_state($d);
if (!$ok) fail($err, 403);
$fcm = preg_match('/^[\w:\-]{20,400}$/', (string)($b['fcm'] ?? '')) ? (string)$b['fcm'] : null;
$plat = mb_substr(trim((string)($b['platform'] ?? '')), 0, 40);
q('UPDATE devices SET last_seen=?, ip=?, app_version=COALESCE(?, app_version), fcm_token=COALESCE(?, fcm_token), platform=COALESCE(?, platform) WHERE id=?', [time(), client_ip(), $ver ?: null, $fcm, $plat ?: null, $d['id']]);
device_model_save((string)$d['device_id'], $b);
try { backup_maybe(); } catch (Throwable $e) {}
if ($ver !== '' && version_compare($ver, (string)cfg()['app_version'], '>')) setting_set('app_version', $ver);
json_out(account_payload($d, $code) + ['ikey' => thumb_key((string)$d['device_id']), 'config' => app_config($d, $code)]);
