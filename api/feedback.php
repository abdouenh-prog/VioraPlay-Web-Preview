<?php
// POST {device_id, token?, device_name, message, version} → stores a message for the control panel.
require __DIR__ . '/lib.php';
cors();
if ($_SERVER['REQUEST_METHOD'] !== 'POST') fail('method', 405);
$b = body();
$devId = strtoupper(trim((string)($b['device_id'] ?? '')));
$msg = mb_substr(trim((string)($b['message'] ?? '')), 0, 1000);
if (!valid_device_id($devId)) fail('bad_device');
if (mb_strlen($msg) < 2) fail('empty');
if (ip_blocked(client_ip())) fail('ip_blocked', 403);
if (!rate_ok('fb:' . client_ip(), 5, 3600)) fail('rate_limited', 429);
$d = device_by_token((string)($b['token'] ?? ''), $devId);
q('INSERT INTO feedback(device_id,device_name,code_id,message,app_version,ip,at) VALUES(?,?,?,?,?,?,?)',
  [$devId, mb_substr(trim((string)($b['device_name'] ?? '')), 0, 80), $d['code_id'] ?? null, $msg, mb_substr((string)($b['version'] ?? ''), 0, 20), client_ip(), time()]);
json_out(['ok' => true]);
