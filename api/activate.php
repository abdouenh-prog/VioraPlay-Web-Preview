<?php
// POST {code, device_id, device_name} → activates this device.
// An empty code activates a device the admin registered by its Device ID.
require __DIR__ . '/lib.php';
cors();
if ($_SERVER['REQUEST_METHOD'] !== 'POST') fail('method', 405);
$b = body();
$code = preg_replace('/\D/', '', (string)($b['code'] ?? ''));
$devId = strtoupper(trim((string)($b['device_id'] ?? '')));
$devName = mb_substr(trim((string)($b['device_name'] ?? '')), 0, 80);
if (!valid_device_id($devId)) fail('bad_device');
$ver = mb_substr(trim((string)($b['version'] ?? '')), 0, 20);
$platform = mb_substr(trim((string)($b['platform'] ?? '')), 0, 40);
if (ip_blocked(client_ip())) fail('ip_blocked', 403);
if (!rate_ok('act:' . client_ip(), max(1, cfg_int('act_limit')), 900)) fail('rate_limited', 429);

// added by its Device ID in the panel or on the customer page, or tied to a code made for this one device
function registered_by_id(array $d): bool {
  if (!in_array((string)($d['created_by'] ?? ''), ['', 'trial', 'trial-paid'], true)) return true;
  if (!empty($d['custom_url']) && ($d['created_by'] ?? '') === '') return true; // an older line the admin added with its own link
  if (!$d['code_id']) return false;
  return (bool)q("SELECT 1 FROM codes WHERE id=? AND type='device' AND UPPER(IFNULL(device_id,''))=?", [(int)$d['code_id'], strtoupper((string)$d['device_id'])])->fetchColumn();
}

$pdo = db();
$pdo->beginTransaction();
try {
  $device = q('SELECT * FROM devices WHERE device_id=?', [$devId])->fetch() ?: null;

  if ($code !== '') {
    if (!preg_match('/^\d{5,6}$/', $code)) { $pdo->rollBack(); fail('invalid_code'); }
    $c = q('SELECT * FROM codes WHERE code=?', [$code])->fetch();
    if (!$c) { $pdo->rollBack(); fail('invalid_code'); }
    if ($c['status'] === 'blocked') { $pdo->rollBack(); fail('code_blocked'); }
    if (($c['origin'] ?? '') === 'customer' && ($e = customer_code_error($c)) !== '') { $pdo->rollBack(); fail($e, 403); }
    if ($c['expires_at'] && $c['expires_at'] < time()) { $pdo->rollBack(); fail('code_expired'); }
    if ($c['type'] === 'device' && strcasecmp((string)$c['device_id'], $devId) !== 0) { $pdo->rollBack(); fail('wrong_device'); }
    $already = $device && (int)$device['code_id'] === (int)$c['id'];
    if (!$already && $c['type'] === 'general') {
      $used = (int)q("SELECT COUNT(*) FROM devices WHERE code_id=? AND status!='blocked'", [$c['id']])->fetchColumn();
      if ($used >= (int)$c['max_devices']) { $pdo->rollBack(); fail('max_devices'); }
    }
    if ($device) {
      if ($device['status'] === 'blocked') { $pdo->rollBack(); fail('device_blocked'); }
      // A device coming off a free trial drops the trial line and its end date, so the paid code takes over.
      if (($device['created_by'] ?? '') === 'trial') q("UPDATE devices SET code_id=?, custom_url=NULL, expires_at=NULL, created_by='trial-paid' WHERE id=?", [$c['id'], $device['id']]);
      else q('UPDATE devices SET code_id=? WHERE id=?', [$c['id'], $device['id']]);
    } else {
      q('INSERT INTO devices(device_id,name,code_id,status,created_at) VALUES(?,?,?,?,?)', [$devId, $devName, $c['id'], 'active', time()]);
    }
  } elseif (!$device || !registered_by_id($device)) {
    // a device that only ever came in with a code (or a trial) is not signed in by its Device ID alone
    $pdo->rollBack(); fail('device_unknown');
  } elseif (cfg()['allow_device_activation'] !== '1' && !q("SELECT 1 FROM codes WHERE id=? AND origin='customer' AND type='device'", [(int)$device['code_id']])->fetchColumn()) {
    // a TV the customer linked on the customer page signs in by its Device ID even when that is off for other devices
    $pdo->rollBack(); fail('device_activation_off');
  }

  $device = q('SELECT * FROM devices WHERE device_id=?', [$devId])->fetch();
  [$ok, $err] = access_state($device);
  if (!$ok) { $pdo->rollBack(); fail($err, 403); }

  $token = $device['token'] ?: bin2hex(random_bytes(32));
  q('UPDATE devices SET token=?, ip=?, user_agent=?, last_seen=?, activated_at=COALESCE(activated_at,?), name=CASE WHEN name=\'\' THEN ? ELSE name END, app_version=?, platform=? WHERE id=?',
    [$token, client_ip(), mb_substr($_SERVER['HTTP_USER_AGENT'] ?? '', 0, 250), time(), time(), $devName, $ver ?: null, $platform ?: null, $device['id']]);
  $pdo->commit();
} catch (Throwable $e) {
  if ($pdo->inTransaction()) $pdo->rollBack();
  error_log('activate: ' . $e->getMessage());
  fail('server', 500);
}
device_model_save($devId, $b);
$device = q('SELECT * FROM devices WHERE device_id=?', [$devId])->fetch();
[, , $device, $code] = access_state($device);
json_out(account_payload($device, $code) + ['config' => app_config($device, $code)]);
