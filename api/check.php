<?php
// POST {token, device_id} → is this device still allowed to watch?
require __DIR__ . '/lib.php';
cors();
$b = body();
$d = device_by_token((string)($b['token'] ?? ''), strtoupper((string)($b['device_id'] ?? '')));
if (!$d) fail('signed_out', 401);
[$ok, $err, $d, $code] = access_state($d);
if (!$ok) fail($err, 403);
q('UPDATE devices SET last_seen=?, ip=? WHERE id=?', [time(), client_ip(), $d['id']]);
json_out(account_payload($d, $code));
