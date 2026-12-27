<?php
// POST {device_id, device_name, phone?} → gives this device a free trial line, once.
// The line comes from the IPTV panel's reseller API (or the panel's pool of ready lines);
// the reseller API key never leaves this server.
require __DIR__ . '/lib.php';
cors();
if ($_SERVER['REQUEST_METHOD'] !== 'POST') fail('method', 405);
$b = body();
$t = cfg()['trial'];
if (empty($t['enabled']) && !(($b['via'] ?? '') === 'demo' && cfg()['show_demo'] === '1')) fail('trial_off');

$devId = strtoupper(trim((string)($b['device_id'] ?? '')));
$devName = mb_substr(trim((string)($b['device_name'] ?? '')), 0, 80);
$ver = mb_substr(trim((string)($b['version'] ?? '')), 0, 20);
$platform = mb_substr(trim((string)($b['platform'] ?? '')), 0, 40);
if (!valid_device_id($devId)) fail('bad_device');
$ip = client_ip();
if (ip_blocked($ip)) fail('ip_blocked', 403);
if (!rate_ok('trial:' . $ip, 5, 3600)) fail('rate_limited', 429);

$phone = '';
if (!empty($t['phone'])) {
  $phone = preg_replace('/\D/', '', (string)($b['phone'] ?? ''));
  if (strlen($phone) < 8 || strlen($phone) > 15) fail('bad_phone');
}
if (is_vpn($ip)) fail('vpn_blocked', 403);

$now = time();
$device = q('SELECT * FROM devices WHERE device_id=?', [$devId])->fetch() ?: null;
if ($device && $device['status'] === 'blocked') fail('device_blocked', 403);
if ($device && ($device['code_id'] || $device['custom_url'])) {
  [$ok] = access_state($device);
  if ($ok) fail('already_active');
}
// One trial per device, per IP (for ip_days) and per phone number.
if (q("SELECT 1 FROM trials WHERE device_id=? AND status='ok'", [$devId])->fetchColumn()) fail('trial_used');
if ((int)$t['ip_days'] > 0 && q("SELECT 1 FROM trials WHERE ip=? AND status='ok' AND source!='test' AND at>?", [$ip, $now - (int)$t['ip_days'] * 86400])->fetchColumn()) fail('trial_used');
if ($phone !== '' && q("SELECT 1 FROM trials WHERE phone=? AND status='ok'", [$phone])->fetchColumn()) fail('trial_used');
if ((int)q("SELECT COUNT(*) FROM trials WHERE status='ok' AND source!='test' AND at>?", [$now - 86400])->fetchColumn() >= max(0, (int)$t['daily'])) fail('trial_limit');

// Credit guard: a trial must be free. If the panel's balance drops, trials are switched off at once.
$guard = $t['mode'] !== 'pool' && !empty($t['guard']);
$before = $guard ? panel_balance($t) : null;
$guardMsg = null;
[$url, $lineId, $err, $msg] = trial_line($t, 'VioraPlayer trial ' . $devId);
if ($url && $before !== null) {
  $after = panel_balance($t);
  if ($after !== null && $after < $before) {
    $t2 = cfg()['trial']; $t2['enabled'] = 0;
    setting_set('trial', json_encode($t2, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES));
    log_action('app', 'trial_guard', "credits $before → $after");
    $guardMsg = "GUARD: credits $before → $after, trials switched off";
  }
}
q('INSERT INTO trials(device_id,ip,phone,status,error,line_id,source,at) VALUES(?,?,?,?,?,?,?,?)',
  [$devId, $ip, $phone ?: null, $url ? 'ok' : 'fail', $url ? $guardMsg : trim($err . ' ' . $msg), $lineId, $t['mode'] === 'pool' ? 'pool' : 'api', $now]);
if (!$url) { error_log('trial: ' . $err . ' ' . $msg); fail($err === 'trial_empty' ? 'trial_limit' : 'trial_unavailable', 503); }

$exp = $now + max(1, (int)$t['hours']) * 3600;
$token = ($device['token'] ?? '') ?: bin2hex(random_bytes(32));
$ua = mb_substr($_SERVER['HTTP_USER_AGENT'] ?? '', 0, 250);
if ($device) {
  q("UPDATE devices SET custom_url=?, expires_at=?, status='active', code_id=NULL, created_by='trial', token=?, ip=?, user_agent=?, last_seen=?, activated_at=COALESCE(activated_at,?), app_version=?, platform=?, name=CASE WHEN name='' THEN ? ELSE name END WHERE id=?",
    [$url, $exp, $token, $ip, $ua, $now, $now, $ver ?: null, $platform ?: null, $devName, $device['id']]);
} else {
  q("INSERT INTO devices(device_id,name,status,custom_url,expires_at,token,ip,user_agent,last_seen,activated_at,created_at,created_by,app_version,platform) VALUES(?,?,'active',?,?,?,?,?,?,?,?,'trial',?,?)",
    [$devId, $devName, $url, $exp, $token, $ip, $ua, $now, $now, $now, $ver ?: null, $platform ?: null]);
}
device_model_save($devId, $b);
$device = q('SELECT * FROM devices WHERE device_id=?', [$devId])->fetch();
log_action('app', 'trial_start', $devId . ($phone ? ' · ' . $phone : '') . ($lineId ? ' · #' . $lineId : ''));
json_out(account_payload($device, null) + ['trial' => true, 'ikey' => thumb_key((string)$device['device_id']), 'config' => app_config($device, null)]);
