<?php
// POST {device_id, token?, device_name, report, version} → the app's own report of a hang or a close,
// kept with the customers' messages (marked as an automatic report). Only device, memory and code place.
require __DIR__ . '/lib.php';
cors();
if ($_SERVER['REQUEST_METHOD'] !== 'POST') fail('method', 405);
$b = body();
$devId = strtoupper(trim((string)($b['device_id'] ?? '')));
$rep = mb_substr(trim((string)($b['report'] ?? '')), 0, 900);
if (!valid_device_id($devId)) fail('bad_device');
if (mb_strlen($rep) < 4) fail('empty');
if (ip_blocked(client_ip())) fail('ip_blocked', 403);
if (!rate_ok('diag:' . $devId, 3, 3600) || !rate_ok('diag:' . client_ip(), 10, 3600)) fail('rate_limited', 429);
$d = device_by_token((string)($b['token'] ?? ''), $devId);
q('INSERT INTO feedback(device_id,device_name,code_id,message,app_version,ip,at) VALUES(?,?,?,?,?,?,?)',
  [$devId, mb_substr(trim((string)($b['device_name'] ?? '')), 0, 80), $d['code_id'] ?? null, "⚠ AUTO REPORT\n" . $rep, mb_substr((string)($b['version'] ?? ''), 0, 20), client_ip(), time()]);
json_out(['ok' => true]);
