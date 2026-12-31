<?php
// JSON API for the control panel (same-origin only, cookie session + CSRF header).
// Roles: super (everything), admin (everything except staff and security),
// reseller (creates and manages only their own codes and devices), guest (read-only, secrets hidden).
require __DIR__ . '/lib.php';
$https = (($_SERVER['HTTPS'] ?? '') && $_SERVER['HTTPS'] !== 'off') || (($_SERVER['HTTP_X_FORWARDED_PROTO'] ?? '') === 'https');
session_name('viora_admin');
session_set_cookie_params(['lifetime' => 0, 'path' => '/', 'httponly' => true, 'samesite' => 'Strict', 'secure' => $https]);
session_start();
header('X-Frame-Options: DENY');

$a = $_GET['a'] ?? '';
$post = $_SERVER['REQUEST_METHOD'] === 'POST';
$b = $post && $a !== 'apk_upload' ? body() : [];
if (empty($_SESSION['csrf'])) $_SESSION['csrf'] = bin2hex(random_bytes(16));
if ($post && !in_array($a, ['login', 'setup'], true) && !hash_equals($_SESSION['csrf'], $_SERVER['HTTP_X_CSRF'] ?? '')) fail('csrf', 403);

$str = function ($k, $max = 500) use (&$b) { return mb_substr(trim((string)($b[$k] ?? '')), 0, $max); };
$ts = function ($k) use (&$b) { $v = $b[$k] ?? null; return ($v === null || $v === '' || (int)$v <= 0) ? null : (int)$v; };
$url_ok = function ($u) { return $u === '' || preg_match('#^https?://[^\s]+$#i', $u); };
const ROLES = ['super', 'admin', 'reseller', 'guest'];

/** The signed-in staff member, re-read on every request so disabling an account or "sign out all staff" works at once. */
function current_admin(): ?array {
  $id = $_SESSION['aid'] ?? null;
  if (!$id && !empty($_SESSION['admin'])) { // session from an older version
    $id = q('SELECT id FROM admins WHERE username=?', [$_SESSION['admin']])->fetchColumn() ?: null;
    if ($id) { $_SESSION['aid'] = (int)$id; $_SESSION['ver'] = setting('sess_ver', '0'); }
  }
  if (!$id) return null;
  $r = q('SELECT id,username,email,role,status,last_login,created_at FROM admins WHERE id=?', [$id])->fetch();
  if (!$r || $r['status'] !== 'active' || ($_SESSION['ver'] ?? '') !== setting('sess_ver', '0')) { $_SESSION = []; return null; }
  $r['id'] = (int)$r['id'];
  if (!in_array($r['role'], ROLES, true)) $r['role'] = 'guest';
  return $r;
}
function sign_in(array $r): void {
  session_regenerate_id(true);
  $_SESSION = ['aid' => (int)$r['id'], 'ver' => setting('sess_ver', '0'), 'csrf' => bin2hex(random_bytes(16))];
  q('UPDATE admins SET last_login=? WHERE id=?', [time(), $r['id']]);
}
function me_payload(array $r): array {
  return ['ok' => true, 'admin' => $r['username'], 'role' => $r['role'], 'email' => $r['email'], 'csrf' => $_SESSION['csrf'], 'app_name' => cfg()['app_name'], 'trial_days' => cfg_int('trial_days'),
    'season' => ['theme' => 'none', 'from' => (string)cfg()['season_from'], 'to' => (string)cfg()['season_to']]];
}

switch ($a) {
case 'me':
  $setup = !(int)q('SELECT COUNT(*) FROM admins')->fetchColumn();
  $me = current_admin();
  if ($me) json_out(me_payload($me));
  json_out(['ok' => true, 'admin' => null, 'csrf' => $_SESSION['csrf'], 'setup' => $setup, 'setup_locked' => $setup && SETUP_KEY === 'CHANGE-ME']);

case 'setup':
  if ((int)q('SELECT COUNT(*) FROM admins')->fetchColumn()) fail('already_set_up', 403);
  if (SETUP_KEY === 'CHANGE-ME') fail('setup_locked', 403);
  if (!rate_ok('setup:' . client_ip(), 10, 900)) fail('rate_limited', 429);
  if (!hash_equals(SETUP_KEY, (string)($b['key'] ?? ''))) fail('bad_setup_key', 403);
  $u = $str('username', 40); $p = (string)($b['password'] ?? '');
  if (!preg_match('/^[A-Za-z0-9_.-]{3,40}$/', $u)) fail('bad_username');
  if (strlen($p) < 8) fail('weak_password');
  q("INSERT INTO admins(username,pass_hash,role,status,created_at) VALUES(?,?,'super','active',?)", [$u, password_hash($p, PASSWORD_DEFAULT), time()]);
  $r = q('SELECT * FROM admins WHERE username=?', [$u])->fetch();
  sign_in($r); log_action($u, 'setup');
  json_out(me_payload(current_admin()));

case 'login':
  if (!rate_ok('login:' . client_ip(), 10, 900)) fail('rate_limited', 429);
  $r = q('SELECT * FROM admins WHERE username=?', [$str('username', 40)])->fetch();
  if (!$r || !password_verify((string)($b['password'] ?? ''), $r['pass_hash'])) fail('bad_login', 401);
  if ($r['status'] !== 'active') fail('account_disabled', 403);
  q('DELETE FROM hits WHERE k=?', ['login:' . client_ip()]); // only failed attempts count
  sign_in($r); log_action($r['username'], 'login');
  json_out(me_payload(current_admin()));
}

$me = current_admin();
if (!$me) fail('auth', 401);
$admin = $me['username']; $role = $me['role'];
$guest = $role === 'guest';
$reseller = $role === 'reseller';

/** What each role may change. Reading is open to every role (guests see secrets masked). */
function can(string $role, string $perm): bool {
  if ($role === 'super') return true;
  if ($role === 'admin') return !in_array($perm, ['staff', 'security'], true);
  if ($role === 'reseller') return in_array($perm, ['codes', 'devices'], true);
  return false;
}
function need(string $perm): void { global $role; if (!can($role, $perm)) fail('forbidden', 403); }
function mask($s): string { $s = (string)$s; return $s === '' ? '' : mb_substr($s, 0, 3) . '••••'; }
/** For resellers, an extra SQL condition limiting rows to their own. */
function own(string $alias): string { global $reseller, $admin; return $reseller ? " AND $alias.created_by=" . db()->quote($admin) : ''; }
function own_check(string $table, int $id): void {
  global $reseller, $admin;
  if ($reseller && $id && q("SELECT created_by FROM $table WHERE id=?", [$id])->fetchColumn() !== $admin) fail('forbidden', 403);
}
$log = function ($action, $detail = '') use ($admin) { log_action($admin, $action, $detail); };

switch ($a) {
case 'logout':
  $log('logout'); $_SESSION = []; session_destroy(); json_out(['ok' => true]);

case 'stats':
  $now = time(); $win = max(60, cfg_int('online_window'));
  $E = '(CASE WHEN d.expires_at IS NULL THEN c.expires_at WHEN c.expires_at IS NULL THEN d.expires_at WHEN c.expires_at<d.expires_at THEN c.expires_at ELSE d.expires_at END)';
  $od = own('d'); $oc = own('c');
  $cnt = function ($sql, $p = []) { return (int)q($sql, $p)->fetchColumn(); };
  $days = [];
  $from = strtotime('today') - 29 * 86400; // the dashboard's chart: the last 30 days
  foreach (q("SELECT activated_at FROM devices d WHERE activated_at>=?$od", [$from])->fetchAll() as $r) {
    $k = date('Y-m-d', (int)$r['activated_at']); $days[$k] = ($days[$k] ?? 0) + 1;
  }
  $series = [];
  for ($i = 0; $i < 30; $i++) { $k = date('Y-m-d', $from + $i * 86400); $series[] = ['d' => $k, 'n' => $days[$k] ?? 0]; }
  $out = ['ok' => true,
    'codes' => $cnt("SELECT COUNT(*) FROM codes c WHERE c.origin!='customer'$oc"),
    'devices' => $cnt("SELECT COUNT(*) FROM devices d WHERE 1$od"),
    'active' => $cnt("SELECT COUNT(*) FROM devices d LEFT JOIN codes c ON c.id=d.code_id WHERE d.status='active' AND ($E IS NULL OR $E>CAST(? AS INTEGER))$od", [$now]),
    'expired' => $cnt("SELECT COUNT(*) FROM devices d LEFT JOIN codes c ON c.id=d.code_id WHERE (d.status='expired' OR (d.status!='blocked' AND $E IS NOT NULL AND $E<=CAST(? AS INTEGER)))$od", [$now]),
    'blocked' => $cnt("SELECT COUNT(*) FROM devices d WHERE d.status='blocked'$od"),
    'online' => $cnt("SELECT COUNT(*) FROM devices d WHERE last_seen>?$od", [$now - $win]),
    'today' => $cnt("SELECT COUNT(*) FROM devices d WHERE last_seen>?$od", [$now - 86400]),
    'expiring' => $cnt("SELECT COUNT(*) FROM devices d LEFT JOIN codes c ON c.id=d.code_id WHERE d.status='active' AND $E>CAST(? AS INTEGER) AND $E<=CAST(? AS INTEGER)$od", [$now, $now + 7 * 86400]),
    'feedback' => $reseller ? 0 : $cnt('SELECT COUNT(*) FROM feedback WHERE is_read=0'),
    'reports' => $reseller ? 0 : $cnt("SELECT COUNT(*) FROM reports WHERE status='open'"),
    'series' => $series,
    'soon' => ints(q("SELECT d.id,d.device_id,d.name,d.model,$E AS expires_at,c.code,c.name AS code_name FROM devices d LEFT JOIN codes c ON c.id=d.code_id WHERE d.status='active' AND $E>CAST(? AS INTEGER)$od ORDER BY 4 LIMIT 6", [$now])->fetchAll()),
    'logs' => $reseller ? [] : ints(q('SELECT id,at,admin,action,detail FROM logs ORDER BY id DESC LIMIT 8')->fetchAll()),
  ];
  if ($guest) foreach ($out['soon'] as &$r) { $r['device_id'] = mask($r['device_id']); $r['code'] = mask($r['code']); }
  json_out($out);

/* ---------- playlist codes ---------- */
case 'codes':
  $like = '%' . ($_GET['q'] ?? '') . '%';
  $rows = ints(q("SELECT c.*, (SELECT COUNT(*) FROM devices d WHERE d.code_id=c.id AND d.status!='blocked') AS used FROM codes c WHERE c.origin!='customer' AND (c.name LIKE ? OR c.code LIKE ? OR IFNULL(c.device_id,'') LIKE ?)" . own('c') . " ORDER BY c.id DESC LIMIT 500", [$like, $like, $like])->fetchAll());
  if ($guest) foreach ($rows as &$r) { foreach (['code', 'device_id', 'm3u_url', 'xt_server', 'xt_user', 'xt_pass'] as $k) $r[$k] = mask($r[$k]); }
  json_out(['ok' => true, 'items' => $rows]);

case 'code_gen':
  for ($i = 0; $i < 50; $i++) { // new codes are always 6 digits
    $c = (string)random_int(100000, 999999);
    if (!q('SELECT 1 FROM codes WHERE code=?', [$c])->fetchColumn()) json_out(['ok' => true, 'code' => $c]);
  }
  fail('no_free_code');

case 'code_save':
  need('codes');
  $id = (int)($b['id'] ?? 0); own_check('codes', $id);
  if ($id && q("SELECT origin FROM codes WHERE id=?", [$id])->fetchColumn() === 'customer') fail('customer_code');
  $code = preg_replace('/\D/', '', $str('code', 6));
  $type = ($b['type'] ?? '') === 'device' ? 'device' : 'general';
  $source = ($b['source'] ?? '') === 'xtream' ? 'xtream' : 'm3u';
  $devId = strtoupper($str('device_id', 64));
  $m3u = $str('m3u_url', 2000); $xs = $str('xt_server', 500);
  // new codes are 6 digits; an older 5-digit code can still be edited as long as its number stays the same
  $old = $id ? (string)q('SELECT code FROM codes WHERE id=?', [$id])->fetchColumn() : '';
  if (!preg_match('/^\d{6}$/', $code) && !($old !== '' && $code === $old && preg_match('/^\d{5}$/', $code))) fail('bad_code');
  if (q('SELECT 1 FROM codes WHERE code=? AND id!=?', [$code, $id])->fetchColumn()) fail('code_taken');
  if ($type === 'device' && !valid_device_id($devId)) fail('bad_device');
  if ($source === 'm3u' && ($m3u === '' || !$url_ok($m3u))) fail('bad_url');
  if ($source === 'xtream' && ($xs === '' || !$url_ok($xs) || $str('xt_user') === '' || $str('xt_pass') === '')) fail('bad_xtream');
  $v = [$str('name', 80), $code, $type, max(1, min(9999, (int)($b['max_devices'] ?? 1))), $type === 'device' ? $devId : null, $source,
        $source === 'm3u' ? $m3u : null, $source === 'xtream' ? $xs : null, $source === 'xtream' ? $str('xt_user', 200) : null, $source === 'xtream' ? $str('xt_pass', 200) : null,
        $ts('expires_at'), ($b['status'] ?? '') === 'blocked' ? 'blocked' : 'active', empty($b['block_vpn']) ? 0 : 1, $str('note', 500), empty($b['ad_free']) ? 0 : 1];
  if ($id) q('UPDATE codes SET name=?,code=?,type=?,max_devices=?,device_id=?,source=?,m3u_url=?,xt_server=?,xt_user=?,xt_pass=?,expires_at=?,status=?,block_vpn=?,note=?,ad_free=? WHERE id=?', array_merge($v, [$id]));
  else { q('INSERT INTO codes(name,code,type,max_devices,device_id,source,m3u_url,xt_server,xt_user,xt_pass,expires_at,status,block_vpn,note,ad_free,created_at,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)', array_merge($v, [time(), $admin])); $id = (int)db()->lastInsertId(); }
  $log(!empty($b['id']) ? 'code_edit' : 'code_add', $code . ($v[0] !== '' ? ' · ' . $v[0] : ''));
  json_out(['ok' => true, 'id' => $id]);

/* ---------- customer codes (made by customers on /my, with their own playlist) ---------- */
case 'cust_codes':
  need('codes'); if ($reseller) fail('forbidden', 403);
  $like = '%' . ($_GET['q'] ?? '') . '%'; $now = time(); $day = strtotime('today');
  $rows = ints(q("SELECT c.id,c.name,c.code,c.type,c.device_id,c.source,c.m3u_url,c.xt_server,c.max_devices,c.status,c.created_at,
      (SELECT COUNT(*) FROM devices d WHERE d.code_id=c.id AND d.status!='blocked') AS used,
      (SELECT MAX(d.last_seen) FROM devices d WHERE d.code_id=c.id) AS last_seen
    FROM codes c WHERE c.origin='customer' AND (c.name LIKE ? OR c.code LIKE ? OR IFNULL(c.m3u_url,'') LIKE ? OR IFNULL(c.xt_server,'') LIKE ? OR IFNULL(c.device_id,'') LIKE ?) ORDER BY c.id DESC LIMIT 500", [$like, $like, $like, $like, $like])->fetchAll());
  // the customer's link stays private: only its server name is shown
  foreach ($rows as &$r) { $r['host'] = (string)parse_url((string)($r['source'] === 'xtream' ? $r['xt_server'] : $r['m3u_url']), PHP_URL_HOST) . (($p = parse_url((string)($r['source'] === 'xtream' ? $r['xt_server'] : $r['m3u_url']), PHP_URL_PORT)) ? ':' . $p : ''); unset($r['m3u_url'], $r['xt_server']); if ($guest) { $r['code'] = mask($r['code']); $r['device_id'] = mask((string)$r['device_id']); } }
  unset($r);
  $c = function ($w, $p = []) { return (int)q("SELECT COUNT(*) FROM codes c WHERE c.origin='customer' AND $w", $p)->fetchColumn(); };
  json_out(['ok' => true, 'items' => $rows, 'stats' => ['total' => $c('1'), 'active' => $c("c.status='active'"),
    'today' => $c('c.created_at>=?', [$day]), 'blocked' => $c("c.status='blocked'"), 'pending' => $c("c.status='pending'")]]);

case 'cust_status':
  need('codes'); if ($reseller) fail('forbidden', 403);
  $id = (int)($b['id'] ?? 0); $st = (string)($b['status'] ?? '');
  if (!in_array($st, ['active', 'blocked'], true)) fail('bad_status');
  $c = q("SELECT code FROM codes WHERE id=? AND origin='customer'", [$id])->fetchColumn(); if ($c === false) fail('not_found', 404);
  q('UPDATE codes SET status=? WHERE id=?', [$st, $id]); $log('cust_' . $st, (string)$c); json_out(['ok' => true]);

case 'cust_delete':
  need('codes'); if ($reseller) fail('forbidden', 403);
  $id = (int)($b['id'] ?? 0);
  $c = q("SELECT code FROM codes WHERE id=? AND origin='customer'", [$id])->fetchColumn(); if ($c === false) fail('not_found', 404);
  q('DELETE FROM devices WHERE code_id=?', [$id]); q('DELETE FROM codes WHERE id=?', [$id]); $log('cust_delete', (string)$c); json_out(['ok' => true]);

case 'code_delete':
  need('codes'); $id = (int)($b['id'] ?? 0); own_check('codes', $id);
  $c = q('SELECT code FROM codes WHERE id=?', [$id])->fetchColumn();
  q('DELETE FROM codes WHERE id=?', [$id]); $log('code_delete', (string)$c); json_out(['ok' => true]);

/* ---------- devices / activations ---------- */
case 'devices':
  $now = time(); $win = max(60, cfg_int('online_window'));
  $like = '%' . ($_GET['q'] ?? '') . '%';
  $where = '(d.name LIKE ? OR d.device_id LIKE ? OR IFNULL(c.code,\'\') LIKE ? OR IFNULL(c.name,\'\') LIKE ? OR IFNULL(d.model,\'\') LIKE ?)';
  $p = [$like, $like, $like, $like, $like];
  if ($cid = (int)($_GET['code_id'] ?? 0)) { $where .= ' AND d.code_id=?'; $p[] = $cid; }
  $st = $_GET['status'] ?? '';
  $E = '(CASE WHEN d.expires_at IS NULL THEN c.expires_at WHEN c.expires_at IS NULL THEN d.expires_at WHEN c.expires_at<d.expires_at THEN c.expires_at ELSE d.expires_at END)';
  if ($st === 'active') { $where .= " AND d.status='active' AND ($E IS NULL OR $E>CAST(? AS INTEGER))"; $p[] = $now; }
  elseif ($st === 'expired') { $where .= " AND (d.status='expired' OR (d.status!='blocked' AND $E IS NOT NULL AND $E<=CAST(? AS INTEGER)))"; $p[] = $now; }
  elseif ($st === 'blocked') $where .= " AND d.status='blocked'";
  elseif ($st === 'online') { $where .= ' AND d.last_seen>?'; $p[] = $now - $win; }
  if ($exp = (int)($_GET['expiring'] ?? 0)) { $where .= " AND d.status='active' AND $E>CAST(? AS INTEGER) AND $E<=CAST(? AS INTEGER)"; array_push($p, $now, $now + $exp * 86400); }
  $order = $exp ? "$E ASC" : 'd.id DESC';
  $rows = ints(q("SELECT d.id,d.device_id,d.name,d.code_id,d.status,d.custom_url,d.block_vpn,d.expires_at,d.ip,d.user_agent,d.last_seen,d.activated_at,d.created_at,d.created_by,d.app_version,d.platform,d.model,(d.token IS NOT NULL) AS signed_in,(d.last_seen>$now-$win) AS online,c.name AS code_name,c.code,c.expires_at AS code_expires,$E AS eff_expires FROM devices d LEFT JOIN codes c ON c.id=d.code_id WHERE $where" . own('d') . " ORDER BY $order LIMIT 2000", $p)->fetchAll());
  if ($guest) foreach ($rows as &$r) { foreach (['device_id', 'custom_url', 'ip', 'code'] as $k) $r[$k] = mask($r[$k]); $r['user_agent'] = ''; }
  json_out(['ok' => true, 'items' => $rows, 'online_window' => $win]);

case 'device_save':
  need('devices');
  $id = (int)($b['id'] ?? 0); own_check('devices', $id);
  $devId = strtoupper($str('device_id', 64)); $url = $str('custom_url', 2000);
  $status = in_array($b['status'] ?? '', ['active', 'expired', 'blocked'], true) ? $b['status'] : 'active';
  $cid = (int)($b['code_id'] ?? 0) ?: null;
  if (!valid_device_id($devId)) fail('bad_device');
  if (!$url_ok($url)) fail('bad_url');
  if (q('SELECT 1 FROM devices WHERE device_id=? AND id!=?', [$devId, $id])->fetchColumn()) fail('device_taken');
  if ($cid && !q('SELECT 1 FROM codes c WHERE id=?' . own('c'), [$cid])->fetchColumn()) fail('bad_code');
  $v = [$str('name', 80), $devId, $cid, $status, $url ?: null, empty($b['block_vpn']) ? 0 : 1, $ts('expires_at')];
  if ($id) q('UPDATE devices SET name=?,device_id=?,code_id=?,status=?,custom_url=?,block_vpn=?,expires_at=? WHERE id=?', array_merge($v, [$id]));
  else { q('INSERT INTO devices(name,device_id,code_id,status,custom_url,block_vpn,expires_at,created_at,created_by) VALUES(?,?,?,?,?,?,?,?,?)', array_merge($v, [time(), $admin])); $id = (int)db()->lastInsertId(); }
  $log(!empty($b['id']) ? 'device_edit' : 'device_add', $devId . ($v[0] !== '' ? ' · ' . $v[0] : ''));
  json_out(['ok' => true, 'id' => $id]);

case 'device_status':
  need('devices'); $id = (int)($b['id'] ?? 0); own_check('devices', $id);
  $s = in_array($b['status'] ?? '', ['active', 'expired', 'blocked'], true) ? $b['status'] : 'active';
  q('UPDATE devices SET status=? WHERE id=?', [$s, $id]);
  $log('device_' . ($s === 'blocked' ? 'block' : 'unblock'), (string)q('SELECT device_id FROM devices WHERE id=?', [$id])->fetchColumn());
  json_out(['ok' => true]);

case 'device_signout':
  need('devices'); $id = (int)($b['id'] ?? 0); own_check('devices', $id);
  q('UPDATE devices SET token=NULL WHERE id=?', [$id]); $log('device_signout', (string)q('SELECT device_id FROM devices WHERE id=?', [$id])->fetchColumn()); json_out(['ok' => true]);

case 'device_delete':
  need('devices'); $id = (int)($b['id'] ?? 0); own_check('devices', $id);
  $d = q('SELECT device_id FROM devices WHERE id=?', [$id])->fetchColumn();
  q('DELETE FROM devices WHERE id=?', [$id]); $log('device_delete', (string)$d); json_out(['ok' => true]);

/* ---------- settings ---------- */
case 'settings':
  if ($reseller) fail('forbidden', 403);
  $c = cfg();
  if ($guest) { foreach (['tmdb_key', 'fcm_sa', 'default_url', 'ip_block'] as $k) $c[$k] = mask($c[$k]); $c['trial']['pool'] = array_map('mask', (array)$c['trial']['pool']); }
  elseif ($role !== 'super') { foreach (['tmdb_key', 'fcm_sa'] as $k) $c[$k] = mask($c[$k]); }
  if ($role !== 'super') $c['trial']['api_key'] = mask($c['trial']['api_key']);
  if ($role === 'super' && $c['fcm_sa'] !== '') { $sa = json_decode($c['fcm_sa'], true); $c['fcm_sa'] = '•••• ' . ($sa['client_email'] ?? 'saved'); }
  $apk = is_file(apk_path()) ? ['size' => filesize(apk_path()), 'at' => (int)setting('apk_at', '0'), 'dl' => (int)setting('apk_dl', '0')] : null;
  $apkPh = is_file(apk_path('phone')) && apk_ver('phone') !== '' ? ['ver' => apk_ver('phone'), 'size' => filesize(apk_path('phone')), 'at' => (int)setting('apk_at_phone', '0'), 'dl' => (int)setting('apk_dl_phone', '0')] : null;
  // which app version each device runs (the Android app reports "app 1.4")
  $vers = [];
  foreach (q("SELECT platform, COUNT(*) AS n FROM devices WHERE platform LIKE 'app %' AND last_seen>? GROUP BY platform", [time() - 30 * 86400])->fetchAll() as $r) $vers[substr($r['platform'], 4)] = (int)$r['n'];
  uksort($vers, function ($a, $b) { return version_compare($b, $a); });
  json_out(['ok' => true, 'settings' => $c, 'onesignal' => fcm_ready(), 'fcm' => fcm_ready(), 'apk' => $apk, 'apk_phone' => $apkPh, 'app_versions' => $vers,
    'backups' => $role === 'super' ? backup_list() : [], 'backup_at' => (int)setting('backup_at', '0')]);

case 'settings_save':
  $skipped = 0;
  need('settings');
  $in = is_array($b['settings'] ?? null) ? $b['settings'] : [];
  $def = defaults(); $changed = [];
  foreach ($in as $k => $v) {
    if (!array_key_exists($k, $def)) continue;
    if (in_array($k, ['tmdb_key', 'fcm_sa'], true)) { if ($role !== 'super') continue; if (strpos((string)$v, '••••') !== false) continue; }
    if ($k === 'fcm_sa' && trim((string)$v) !== '') {
      $sa = json_decode((string)$v, true);
      if (!is_array($sa) || ($sa['type'] ?? '') !== 'service_account' || empty($sa['private_key']) || empty($sa['client_email']) || empty($sa['project_id'])) fail('bad_fcm');
      setting_set('fcm_sa', json_encode(['type' => 'service_account', 'project_id' => $sa['project_id'], 'client_email' => $sa['client_email'], 'private_key' => $sa['private_key']]));
      @unlink(dirname(DB_PATH) . '/fcm.token');
      $changed[] = $k; continue;
    }
    if ($k === 'ads') {
      if (!is_array($v)) continue;
      $ads = array_replace_recursive($def['ads'], $v);
      $ads['networks'] = array_intersect_key($ads['networks'], $def['ads']['networks']);
      $ads['order'] = array_values(array_intersect((array)($v['order'] ?? $def['ads']['order']), array_keys($def['ads']['networks'])));
      $ads['house'] = array_values(array_slice(array_map(function ($h) {
        return ['title' => mb_substr((string)($h['title'] ?? ''), 0, 80), 'img' => preg_match('#^https?://#i', (string)($h['img'] ?? '')) ? mb_substr((string)$h['img'], 0, 1000) : '',
                'link' => preg_match('#^https?://#i', (string)($h['link'] ?? '')) ? mb_substr((string)$h['link'], 0, 1000) : '', 'off' => empty($h['off']) ? 0 : 1];
      }, is_array($v['house'] ?? null) ? $v['house'] : []), 0, 30));
      foreach (['first_delay' => [0, 3600], 'interval' => [0, 1440], 'max_count' => [0, 100], 'period' => [1, 1440], 'duration' => [3, 120], 'skip_after' => [0, 120]] as $n => [$lo, $hi]) $ads[$n] = max($lo, min($hi, (int)$ads[$n]));
      foreach (['hours_from', 'hours_to'] as $n) $ads[$n] = preg_match('/^([01]\d|2[0-3]):[0-5]\d$/', (string)$ads[$n]) ? $ads[$n] : '';
      $ads['audience'] = $ads['audience'] === 'demo' ? 'demo' : 'all';
      $ads['inline'] = ['grid' => empty($ads['inline']['grid']) ? 0 : 1, 'every' => max(2, min(30, (int)($ads['inline']['every'] ?? 5))), 'details' => empty($ads['inline']['details']) ? 0 : 1];
      foreach ($ads['networks'] as $n => $x) $ads['networks'][$n] = array_intersect_key($x, $def['ads']['networks'][$n]); // only known fields

      setting_set('ads', json_encode($ads, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES));
    } elseif ($k === 'trial') {
      if (!is_array($v)) continue;
      $cur = cfg()['trial'];
      $key = trim((string)($v['api_key'] ?? ''));
      if ($role !== 'super' || strpos($key, '••••') !== false) $key = $cur['api_key'];
      $apiUrl = trim((string)($v['api_url'] ?? ''));
      if ($apiUrl !== '' && !preg_match('#^https://\S+$#i', $apiUrl)) fail('bad_url');
      $pool = [];
      foreach (array_slice((array)($v['pool'] ?? []), 0, 1000) as $u) {
        $u = trim((string)$u);
        if ($u === '') continue;
        if (strpos($u, '••••') !== false) { $pool = $cur['pool']; break; }
        if (!preg_match('#^https?://\S+$#i', $u)) { $skipped++; continue; }
        $pool[] = mb_substr($u, 0, 2000);
      }
      $tr = [
        'enabled' => empty($v['enabled']) ? 0 : 1, 'mode' => ($v['mode'] ?? '') === 'pool' ? 'pool' : 'api',
        'api_url' => mb_substr($apiUrl, 0, 500), 'api_key' => mb_substr($key, 0, 200),
        'sub' => preg_replace('/[^A-Za-z0-9_-]/', '', (string)($v['sub'] ?? '0')), 'pack' => preg_replace('/[^A-Za-z0-9_,-]/', '', (string)($v['pack'] ?? '')),
        'country' => strtoupper(preg_replace('/[^A-Za-z]/', '', (string)($v['country'] ?? ''))),
        'hours' => max(1, min(720, (int)($v['hours'] ?? 24))), 'daily' => max(0, min(1000, (int)($v['daily'] ?? 5))),
        'ip_days' => max(0, min(365, (int)($v['ip_days'] ?? 30))), 'phone' => empty($v['phone']) ? 0 : 1, 'guard' => array_key_exists('guard', $v) && empty($v['guard']) ? 0 : 1, 'pool' => array_values(array_unique($pool)),
      ];
      setting_set('trial', json_encode($tr, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES));
    } elseif ($k === 'slider') {
      if (!is_array($v)) continue;
      $url = function ($x) { $x = trim((string)$x); return preg_match('#^https?://\S+$#i', $x) ? mb_substr($x, 0, 1000) : ''; };
      $sl = [
        'enabled' => empty($v['enabled']) ? 0 : 1,
        'source' => in_array($v['source'] ?? '', ['custom', 'auto', 'mix'], true) ? $v['source'] : 'mix',
        'interval' => max(3, min(30, (int)($v['interval'] ?? 6))),
        'auto_count' => max(0, min(10, (int)($v['auto_count'] ?? 5))),
        'slides' => [],
      ];
      foreach (array_slice(is_array($v['slides'] ?? null) ? $v['slides'] : [], 0, 20) as $x) {
        $img = $url($x['img'] ?? '');
        if ($img === '') { $skipped++; continue; }
        $sl['slides'][] = ['img' => $img, 'title' => mb_substr(trim((string)($x['title'] ?? '')), 0, 80), 'text' => mb_substr(trim((string)($x['text'] ?? '')), 0, 200),
          'tag' => mb_substr(trim((string)($x['tag'] ?? '')), 0, 24), 'target' => mb_substr(trim((string)($x['target'] ?? '')), 0, 1000), 'off' => empty($x['off']) ? 0 : 1];
      }
      setting_set('slider', json_encode($sl, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES));
    } elseif ($k === 'local_channels') {
      // Local content: live channels, movies and series (with episodes) added from the panel.
      if (!is_array($v)) continue;
      $list = [];
      $clean = function ($u) {
        $u = trim((string)$u);
        if ($u === '') return '';
        if (!preg_match('#^[a-z][a-z0-9+.-]*://#i', $u)) $u = 'https://' . ltrim($u, '/');
        return preg_match('#^(https?|rtmps?|rtsp)://\S+$#i', $u) ? mb_substr($u, 0, 2000) : '';
      };
      foreach (array_slice($v, 0, 500) as $ch) {
        if (!is_array($ch)) continue;
        $type = in_array($ch['type'] ?? '', ['live', 'movie', 'series'], true) ? $ch['type'] : 'live';
        $it = ['type' => $type, 'name' => mb_substr(trim((string)($ch['name'] ?? '')), 0, 120) ?: ($type === 'live' ? 'Channel' : 'Untitled'),
          'group' => mb_substr(trim((string)($ch['group'] ?? '')), 0, 60),
          'logo' => preg_match('#^https?://#i', (string)($ch['logo'] ?? '')) ? mb_substr((string)$ch['logo'], 0, 1000) : '',
          'plot' => mb_substr(trim((string)($ch['plot'] ?? '')), 0, 3000),
          'year' => preg_match('/^(19|20)\d\d$/', trim((string)($ch['year'] ?? ''))) ? trim((string)$ch['year']) : '',
          'home' => empty($ch['home']) ? 0 : 1, 'web' => empty($ch['web']) ? 0 : 1, 'off' => empty($ch['off']) ? 0 : 1];
        if ($type === 'series') {
          $eps = [];
          foreach (array_slice((array)($ch['episodes'] ?? []), 0, 1000) as $e) {
            $u = $clean($e['url'] ?? '');
            if ($u === '') continue;
            $eps[] = ['s' => max(1, min(99, (int)($e['s'] ?? 1))), 'e' => max(1, min(9999, (int)($e['e'] ?? (count($eps) + 1)))), 'title' => mb_substr(trim((string)($e['title'] ?? '')), 0, 120), 'url' => $u];
          }
          if (!$eps) { $skipped++; continue; }
          $it['episodes'] = $eps;
        } else {
          $u = $clean($ch['url'] ?? '');
          if ($u === '') { $skipped++; continue; }
          $it['url'] = $u;
        }
        $list[] = $it;
      }
      setting_set('local_channels', json_encode($list, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES));
    } else {
      $v = mb_substr(trim((string)$v), 0, in_array($k, ['privacy_text', 'about_text', 'contact_text'], true) ? 20000 : 2000);
      if (in_array($k, ['default_url', 'privacy_url', 'purchase_url', 'cust_url'], true) && !$url_ok($v)) fail('bad_url');
      if ($k === 'renew_link' && $v !== '' && !preg_match('/^\+?[\d\s()-]{6,20}$/', $v) && !$url_ok($v)) fail('bad_url');
      if ($k === 'renew_days') $v = (string)max(1, min(60, (int)$v));
      if ($k === 'apk_notes') $v = mb_substr($v, 0, 500);
      if (in_array($k, ['allow_device_activation', 'show_demo', 'show_own', 'show_xtream', 'cust_on', 'cust_login', 'cust_paid', 'show_code', 'stream_relay', 'vpn_check', 'vpn_all', 'renew_on'], true)) $v = $v === '1' ? '1' : '0';
      if (in_array($k, ['trial_days', 'act_limit', 'online_window'], true)) $v = (string)max(1, min(100000, (int)$v));
      if (in_array($k, ['cust_devices', 'cust_per_day', 'cust_per_browser'], true)) $v = (string)max(1, min(20, (int)$v));
      if ($k === 'privacy_mode') $v = $v === 'url' ? 'url' : 'text';
      if ($k === 'season_theme' && !in_array($v, ['none', 'ramadan', 'newyear', 'halloween'], true)) $v = 'none';
      if (in_array($k, ['season_from', 'season_to'], true) && $v !== '' && !preg_match('/^\d{4}-\d{2}-\d{2}$/', $v)) fail('bad_date');
      setting_set($k, $v);
    }
    $changed[] = $k;
  }
  if ($changed) $log('settings', implode(', ', $changed));
  json_out(['ok' => true, 'skipped' => $skipped]);

/* ---------- staff ---------- */
case 'staff':
  $rows = $role === 'super' ? q('SELECT id,username,email,role,status,last_login,created_at FROM admins ORDER BY id')->fetchAll()
                            : q('SELECT id,username,email,role,status,last_login,created_at FROM admins WHERE id=?', [$me['id']])->fetchAll();
  json_out(['ok' => true, 'items' => ints($rows), 'me' => $me['id']]);

case 'staff_save':
  need('staff');
  $id = (int)($b['id'] ?? 0);
  $u = $str('username', 40); $email = $str('email', 120); $p = (string)($b['password'] ?? '');
  $r2 = in_array($b['role'] ?? '', ROLES, true) ? $b['role'] : 'guest';
  $status = ($b['status'] ?? '') === 'disabled' ? 'disabled' : 'active';
  if (!preg_match('/^[A-Za-z0-9_.-]{3,40}$/', $u)) fail('bad_username');
  if ($email !== '' && !filter_var($email, FILTER_VALIDATE_EMAIL)) fail('bad_email');
  if (q('SELECT 1 FROM admins WHERE username=? AND id!=?', [$u, $id])->fetchColumn()) fail('username_taken');
  if ($id === $me['id'] && ($r2 !== 'super' || $status !== 'active')) fail('cant_demote_self');
  if ($id && $p !== '' && strlen($p) < 8) fail('weak_password');
  if ($id) {
    q('UPDATE admins SET username=?,email=?,role=?,status=? WHERE id=?', [$u, $email ?: null, $r2, $status, $id]);
    if ($p !== '') q('UPDATE admins SET pass_hash=? WHERE id=?', [password_hash($p, PASSWORD_DEFAULT), $id]);
  } else {
    if (strlen($p) < 8) fail('weak_password');
    q('INSERT INTO admins(username,pass_hash,email,role,status,created_at) VALUES(?,?,?,?,?,?)', [$u, password_hash($p, PASSWORD_DEFAULT), $email ?: null, $r2, $status, time()]);
  }
  $log($id ? 'staff_edit' : 'staff_add', "$u ($r2" . ($status === 'disabled' ? ', disabled' : '') . ')');
  json_out(['ok' => true]);

case 'staff_delete':
  need('staff'); $id = (int)($b['id'] ?? 0);
  if ($id === $me['id']) fail('cant_delete_self');
  $u = q('SELECT username FROM admins WHERE id=?', [$id])->fetchColumn();
  q('DELETE FROM admins WHERE id=?', [$id]); $log('staff_delete', (string)$u); json_out(['ok' => true]);

case 'account_save':
  $r = q('SELECT * FROM admins WHERE id=?', [$me['id']])->fetch();
  if (!password_verify((string)($b['current'] ?? ''), $r['pass_hash'])) fail('bad_password', 401);
  $email = $str('email', 120);
  if ($email !== '' && !filter_var($email, FILTER_VALIDATE_EMAIL)) fail('bad_email');
  $new = (string)($b['new'] ?? '');
  if ($new !== '' && strlen($new) < 8) fail('weak_password');
  q('UPDATE admins SET email=? WHERE id=?', [$email ?: null, $me['id']]);
  if ($new !== '') q('UPDATE admins SET pass_hash=? WHERE id=?', [password_hash($new, PASSWORD_DEFAULT), $me['id']]);
  $log('account', $new !== '' ? 'password' : 'email');
  json_out(['ok' => true]);

case 'password': // kept for older panels
  $r = q('SELECT * FROM admins WHERE id=?', [$me['id']])->fetch();
  if (!password_verify((string)($b['current'] ?? ''), $r['pass_hash'])) fail('bad_password', 401);
  if (strlen((string)($b['new'] ?? '')) < 8) fail('weak_password');
  q('UPDATE admins SET pass_hash=? WHERE id=?', [password_hash((string)$b['new'], PASSWORD_DEFAULT), $me['id']]);
  json_out(['ok' => true]);

/* ---------- notifications ---------- */
case 'notifications':
  if ($reseller) fail('forbidden', 403);
  json_out(['ok' => true, 'items' => ints(q('SELECT * FROM notifications ORDER BY id DESC LIMIT 200')->fetchAll()), 'onesignal' => fcm_ready()]);

case 'notify_send':
  need('notify');
  $title = $str('title', 120); $body = $str('body', 1000); $img = $str('image', 1000); $link = $str('link', 1000);
  $target = in_array($b['target'] ?? '', ['all', 'device', 'code'], true) ? $b['target'] : 'all';
  $tid = $target === 'device' ? strtoupper($str('target_id', 64)) : ($target === 'code' ? (string)(int)($b['target_id'] ?? 0) : null);
  if ($title === '') fail('empty');
  if (!$url_ok($img) || !$url_ok($link)) fail('bad_url');
  if ($target === 'device' && !q('SELECT 1 FROM devices WHERE device_id=?', [$tid])->fetchColumn()) fail('device_unknown');
  if ($target === 'code' && !q('SELECT 1 FROM codes WHERE id=?', [(int)$tid])->fetchColumn()) fail('bad_code');
  $days = max(0, min(365, (int)($b['days'] ?? 7)));
  q('INSERT INTO notifications(title,body,image,link,target,target_id,admin,at,expires_at) VALUES(?,?,?,?,?,?,?,?,?)', [$title, $body, $img ?: null, $link ?: null, $target, $tid, $admin, time(), $days ? time() + $days * 86400 : null]);
  $nid = (int)db()->lastInsertId();
  $pushed = null;
  // Android app (Firebase): everyone through the "all" topic, or the phones of one device / code
  if (!empty($b['push']) && fcm_ready()) {
    if ($target === 'all') $okp = fcm_send(['topic' => 'all'], $title, $body, $img, $link);
    else {
      $toks = $target === 'device' ? q('SELECT fcm_token FROM devices WHERE device_id=? AND fcm_token IS NOT NULL', [$tid])->fetchAll(PDO::FETCH_COLUMN)
                                   : q('SELECT fcm_token FROM devices WHERE code_id=? AND fcm_token IS NOT NULL', [(int)$tid])->fetchAll(PDO::FETCH_COLUMN);
      $okp = false; foreach (array_slice($toks, 0, 200) as $tk) $okp = fcm_send(['token' => $tk], $title, $body, $img, $link) || $okp;
    }
    $pushed = $pushed || $okp;
    if ($okp) q('UPDATE notifications SET pushed=1 WHERE id=?', [$nid]);
  }
  $log('notify', $title . " → $target" . ($tid ? " $tid" : ''));
  json_out(['ok' => true, 'pushed' => $pushed]);

case 'notify_delete':
  need('notify'); q('DELETE FROM notifications WHERE id=?', [(int)($b['id'] ?? 0)]); $log('notify_delete', (string)(int)($b['id'] ?? 0)); json_out(['ok' => true]);

/* ---------- feedback ---------- */
/* ---------- free trials ---------- */
case 'trials':
  need('settings');
  $now = time();
  $rows = q("SELECT t.id,t.device_id,t.ip,t.phone,t.status,t.error,t.line_id,t.source,t.at,(CASE WHEN d.code_id IS NOT NULL THEN 1 ELSE 0 END) AS converted
             FROM trials t LEFT JOIN devices d ON d.device_id=t.device_id ORDER BY t.id DESC LIMIT 100")->fetchAll();
  if ($guest) foreach ($rows as &$r) { $r['phone'] = mask($r['phone']); $r['ip'] = mask($r['ip']); } unset($r);
  json_out(['ok' => true, 'items' => ints($rows),
    'today' => (int)q("SELECT COUNT(*) FROM trials WHERE status='ok' AND source!='test' AND at>?", [$now - 86400])->fetchColumn(),
    'total' => (int)q("SELECT COUNT(*) FROM trials WHERE status='ok' AND source!='test'")->fetchColumn(),
    'paid' => (int)q("SELECT COUNT(*) FROM devices WHERE created_by='trial-paid'")->fetchColumn(),
    'pool' => count((array)cfg()['trial']['pool'])]);

case 'trial_test':
  // Creates one real line through the panel API so the owner can check it in the IPTV panel (free, 1 day).
  if ($role !== 'super') fail('forbidden', 403);
  if (!rate_ok('trialtest:' . $me['id'], 5, 3600)) fail('rate_limited', 429);
  $tc = cfg()['trial'];
  $before = $tc['mode'] === 'pool' ? null : panel_balance($tc);
  [$url, $lineId, $err, $msg] = trial_line($tc, 'VioraPlayer test', true);
  $after = $url && $before !== null ? panel_balance($tc) : null;
  q('INSERT INTO trials(device_id,ip,phone,status,error,line_id,source,at) VALUES(?,?,?,?,?,?,?,?)',
    ['TEST', client_ip(), null, $url ? 'ok' : 'fail', $url ? null : trim($err . ' ' . $msg), $lineId, 'test', time()]);
  $log('trial_test', $url ? 'ok' . ($lineId ? ' #' . $lineId : '') : $err);
  json_out(['ok' => true, 'success' => (bool)$url, 'url' => $url, 'line_id' => $lineId, 'error' => $err, 'message' => $msg, 'before' => $before, 'after' => $after]);

case 'panel_info':
  // Reseller info (balance) and the package / bouquet lists, to pick the trial package.
  if ($role !== 'super') fail('forbidden', 403);
  $tc = cfg()['trial'];
  [$info, $raw, $e1] = panel_call($tc, ['action' => 'reseller']);
  if ($e1 !== '') json_out(['ok' => true, 'error' => $e1]);
  $lists = [];
  foreach (['package', 'bouquet'] as $a) {
    [$j] = panel_call($tc, ['action' => $a]);
    if (!is_array($j)) continue;
    foreach ($j as $x) if (is_array($x) && isset($x['id'])) $lists[] = ['id' => (string)$x['id'], 'name' => (string)($x['name'] ?? $x['package_name'] ?? $x['bouquet_name'] ?? ''), 'from' => $a];
  }
  $flat = [];
  if (is_array($info)) { $i0 = isset($info[0]) && is_array($info[0]) ? $info[0] : $info; foreach ($i0 as $k => $v) if (is_scalar($v) && !preg_match('/key|pass|token|^status$/i', (string)$k)) $flat[(string)$k] = (string)$v; }
  else $flat['reply'] = mb_substr(strip_tags($raw), 0, 200);
  json_out(['ok' => true, 'balance' => is_array($info) ? find_balance($info) : null, 'info' => $flat, 'packages' => $lists]);

case 'trial_delete':
  need('settings');
  if ($guest) fail('forbidden', 403);
  $id = (int)($b['id'] ?? 0);
  q('DELETE FROM trials WHERE id=?', [$id]);
  json_out(['ok' => true]);

case 'feedback':
  if ($reseller) fail('forbidden', 403);
  $rows = ints(q('SELECT f.*, d.custom_url, c.code, c.name AS code_name, c.source, c.m3u_url, c.xt_server, c.xt_user, c.xt_pass FROM feedback f LEFT JOIN devices d ON d.device_id=f.device_id LEFT JOIN codes c ON c.id=COALESCE(f.code_id,d.code_id) ORDER BY f.id DESC LIMIT 300')->fetchAll());
  foreach ($rows as &$r) {
    $r['playlist'] = $guest ? '' : playlist_url(['custom_url' => $r['custom_url']], $r['code'] !== null ? ['source' => $r['source'], 'm3u_url' => $r['m3u_url'], 'xt_server' => $r['xt_server'], 'xt_user' => $r['xt_user'], 'xt_pass' => $r['xt_pass']] : null);
    foreach (['custom_url', 'm3u_url', 'xt_server', 'xt_user', 'xt_pass', 'source'] as $k) unset($r[$k]);
    if ($guest) { $r['device_id'] = mask($r['device_id']); $r['ip'] = mask($r['ip']); $r['code'] = mask($r['code']); }
  }
  json_out(['ok' => true, 'items' => $rows]);

case 'feedback_read':
  need('feedback'); $id = (int)($b['id'] ?? 0);
  if ($id) q('UPDATE feedback SET is_read=1 WHERE id=?', [$id]); else q('UPDATE feedback SET is_read=1');
  json_out(['ok' => true]);

case 'feedback_reply':
  need('feedback');
  $id = (int)($b['id'] ?? 0); $reply = $str('reply', 1000);
  if ($reply === '') fail('empty');
  q('UPDATE feedback SET reply=?, reply_at=?, reply_by=?, is_read=1 WHERE id=?', [$reply, time(), $admin, $id]);
  $log('feedback_reply', (string)$id);
  json_out(['ok' => true, 'reply_at' => time()]);

case 'feedback_delete':
  need('feedback'); q('DELETE FROM feedback WHERE id=?', [(int)($b['id'] ?? 0)]); $log('feedback_delete', (string)(int)($b['id'] ?? 0)); json_out(['ok' => true]);

/* ---------- "not working" reports from the app ---------- */
case 'reports':
  if ($reseller) fail('forbidden', 403);
  $rows = ints(q("SELECT r.*, (SELECT COUNT(DISTINCT device_id) FROM report_by b WHERE b.report_id=r.id) AS devs FROM reports r ORDER BY (r.status='open') DESC, r.cnt DESC, r.last_at DESC LIMIT 500")->fetchAll());
  if ($guest) foreach ($rows as &$r) $r['url'] = '';
  json_out(['ok' => true, 'items' => $rows]);

case 'report_fix':
  need('feedback'); $id = (int)($b['id'] ?? 0);
  q("UPDATE reports SET status='fixed', cnt=0, r_noplay=0, r_freeze=0, r_wrong=0 WHERE id=?", [$id]);
  q('DELETE FROM report_by WHERE report_id=?', [$id]);
  $log('report_fix', (string)q('SELECT name FROM reports WHERE id=?', [$id])->fetchColumn()); json_out(['ok' => true]);

case 'report_delete':
  need('feedback');
  if (!empty($b['all'])) { q('DELETE FROM reports'); q('DELETE FROM report_by'); }
  else { $id = (int)($b['id'] ?? 0); q('DELETE FROM reports WHERE id=?', [$id]); q('DELETE FROM report_by WHERE report_id=?', [$id]); }
  json_out(['ok' => true]);

/* ---------- the Android app file ---------- */

/* ---------- backups (super only) ---------- */
/* ---------- the Android app file for the download page ---------- */
case 'apk_upload':
  need('settings');
  $ver = trim((string)($_GET['ver'] ?? ''));
  if (!preg_match('/^\d{1,3}(\.\d{1,3}){0,3}$/', $ver)) fail('bad_ver');
  $dir = dirname(apk_path()); if (!is_dir($dir)) @mkdir($dir, 0770, true);
  $tmp = $dir . '/upload.tmp';
  $in = fopen('php://input', 'rb'); $out = fopen($tmp, 'wb'); $n = 0;
  while (!feof($in)) { $chunk = (string)fread($in, 1 << 16); $n += strlen($chunk); if ($n > 200 * 1048576) { fclose($out); @unlink($tmp); fail('too_big'); } fwrite($out, $chunk); }
  fclose($in); fclose($out);
  $head = (string)file_get_contents($tmp, false, null, 0, 4);
  $tail = (string)file_get_contents($tmp, false, null, max(0, $n - 300000));
  if ($n < 10000 || $head !== "PK\x03\x04" || strpos($tail, 'AndroidManifest.xml') === false) { @unlink($tmp); fail('bad_apk'); }
  // which of the two it is, read from the file itself: only 64-bit video parts → the phone file; else the TV file
  $cd = (string)file_get_contents($tmp, false, null, max(0, $n - 2097152));
  $kind = (string)($_GET['kind'] ?? '');
  // the box the admin used says which one it is; without one, read it from the file (only 64-bit video parts → the phone file)
  if ($kind !== 'tv' && $kind !== 'phone') $kind = strpos($cd, 'lib/arm64-v8a/') !== false && strpos($cd, 'lib/armeabi-v7a/') === false ? 'phone' : 'tv';
  rename($tmp, apk_path($kind));
  if ($kind === 'phone') { setting_set('apk_ver_phone', $ver); setting_set('apk_at_phone', (string)time()); setting_set('apk_dl_phone', '0'); }
  else { setting_set('apk_ver', $ver); setting_set('apk_at', (string)time()); setting_set('apk_dl', '0'); }
  $log('apk_upload', $ver . ' ' . $kind);
  json_out(['ok' => true, 'size' => $n, 'kind' => $kind]);

case 'apk_delete':
  need('settings');
  $kind = ($b['kind'] ?? '') === 'phone' ? 'phone' : 'tv';
  @unlink(apk_path($kind)); setting_set($kind === 'phone' ? 'apk_ver_phone' : 'apk_ver', ''); $log('apk_delete', $kind); json_out(['ok' => true]);

case 'backup_now':
  need('security'); $f = backup_now('manual'); if (!$f) fail('backup_failed', 500);
  setting_set('backup_at', (string)time()); $log('backup', $f); json_out(['ok' => true, 'name' => $f, 'items' => backup_list()]);

case 'backup_get':
  need('security');
  $f = basename((string)($_GET['f'] ?? ''));
  $path = backup_dir() . '/' . $f;
  if (!preg_match('/^viora-[\w-]+\.sqlite\.gz$/', $f) || !is_file($path)) fail('not_found', 404);
  header('Content-Type: application/gzip'); header('Content-Disposition: attachment; filename="' . $f . '"'); header('Content-Length: ' . filesize($path));
  readfile($path); exit;

case 'backup_delete':
  need('security'); $f = basename((string)($b['name'] ?? ''));
  if (preg_match('/^viora-[\w-]+\.sqlite\.gz$/', $f)) @unlink(backup_dir() . '/' . $f);
  json_out(['ok' => true, 'items' => backup_list()]);

case 'backup_restore':
  need('security');
  $f = basename((string)($_GET['f'] ?? ''));
  $tmp = backup_dir() . '/restore.tmp';
  if ($f !== '') { // one of the saved copies
    if (!preg_match('/^viora-[\w-]+\.sqlite\.gz$/', $f) || !is_file(backup_dir() . '/' . $f)) fail('not_found', 404);
    $raw = (string)file_get_contents(backup_dir() . '/' . $f);
  } else $raw = (string)file_get_contents('php://input'); // a file from the computer
  if (substr($raw, 0, 2) === "\x1f\x8b") $raw = (string)@gzdecode($raw);
  if (substr($raw, 0, 16) !== "SQLite format 3\0") fail('bad_backup');
  file_put_contents($tmp, $raw); unset($raw);
  try {
    $p = new PDO('sqlite:' . $tmp); $have = $p->query("SELECT name FROM sqlite_master WHERE type='table'")->fetchAll(PDO::FETCH_COLUMN); $p = null;
    if (array_diff(['codes', 'devices', 'settings', 'admins'], $have)) throw new Exception('tables');
  } catch (Throwable $e) { @unlink($tmp); fail('bad_backup'); }
  backup_now('before-restore');
  $log('backup_restore', $f ?: 'upload');
  if (!@rename($tmp, DB_PATH)) { @unlink($tmp); fail('backup_failed', 500); }
  json_out(['ok' => true]);

/* ---------- history ---------- */
case 'logs':
  if ($reseller) fail('forbidden', 403);
  $like = '%' . ($_GET['q'] ?? '') . '%';
  $rows = ints(q('SELECT * FROM logs WHERE admin LIKE ? OR action LIKE ? OR IFNULL(detail,\'\') LIKE ? ORDER BY id DESC LIMIT 500', [$like, $like, $like])->fetchAll());
  if ($guest) foreach ($rows as &$r) { $r['ip'] = mask($r['ip']); }
  json_out(['ok' => true, 'items' => $rows]);

case 'log_delete':
  need('history');
  if (!empty($b['all'])) q('DELETE FROM logs'); else q('DELETE FROM logs WHERE id=?', [(int)($b['id'] ?? 0)]);
  json_out(['ok' => true]);

/* ---------- security ---------- */
case 'signout_devices':
  need('security'); $n = q('UPDATE devices SET token=NULL WHERE token IS NOT NULL')->rowCount(); $log('signout_all_devices', (string)$n); json_out(['ok' => true, 'n' => $n]);

case 'signout_staff':
  need('security'); setting_set('sess_ver', bin2hex(random_bytes(6))); log_action($admin, 'signout_all_staff');
  $_SESSION['ver'] = setting('sess_ver'); json_out(['ok' => true]);
}
fail('unknown_action', 404);
