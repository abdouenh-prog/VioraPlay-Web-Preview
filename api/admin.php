<?php
// JSON API for the control panel (same-origin only, cookie session + CSRF header).
require __DIR__ . '/lib.php';
$https = (($_SERVER['HTTPS'] ?? '') && $_SERVER['HTTPS'] !== 'off') || (($_SERVER['HTTP_X_FORWARDED_PROTO'] ?? '') === 'https');
session_name('viora_admin');
session_set_cookie_params(['lifetime' => 0, 'path' => '/', 'httponly' => true, 'samesite' => 'Strict', 'secure' => $https]);
session_start();
header('X-Frame-Options: DENY');

$a = $_GET['a'] ?? '';
$post = $_SERVER['REQUEST_METHOD'] === 'POST';
$b = $post ? body() : [];
$admin = $_SESSION['admin'] ?? null;
if (empty($_SESSION['csrf'])) $_SESSION['csrf'] = bin2hex(random_bytes(16));
if ($post && !in_array($a, ['login', 'setup'], true) && !hash_equals($_SESSION['csrf'], $_SERVER['HTTP_X_CSRF'] ?? '')) fail('csrf', 403);

$str = fn($k, $max = 500) => mb_substr(trim((string)($b[$k] ?? '')), 0, $max);
$ts = function ($k) use ($b) { $v = $b[$k] ?? null; return ($v === null || $v === '' || (int)$v <= 0) ? null : (int)$v; };
$url_ok = fn($u) => $u === '' || preg_match('#^https?://[^\s]+$#i', $u);

switch ($a) {
case 'me':
  $setup = !(int)q('SELECT COUNT(*) FROM admins')->fetchColumn();
  json_out(['ok' => true, 'admin' => $admin, 'csrf' => $_SESSION['csrf'], 'setup' => $setup, 'setup_locked' => $setup && SETUP_KEY === 'CHANGE-ME']);

case 'setup':
  if ((int)q('SELECT COUNT(*) FROM admins')->fetchColumn()) fail('already_set_up', 403);
  if (SETUP_KEY === 'CHANGE-ME') fail('setup_locked', 403);
  if (!rate_ok('setup:' . client_ip(), 10, 900)) fail('rate_limited', 429);
  if (!hash_equals(SETUP_KEY, (string)($b['key'] ?? ''))) fail('bad_setup_key', 403);
  $u = $str('username', 40); $p = (string)($b['password'] ?? '');
  if (!preg_match('/^[A-Za-z0-9_.-]{3,40}$/', $u)) fail('bad_username');
  if (strlen($p) < 8) fail('weak_password');
  q('INSERT INTO admins(username,pass_hash,created_at) VALUES(?,?,?)', [$u, password_hash($p, PASSWORD_DEFAULT), time()]);
  session_regenerate_id(true); $_SESSION['admin'] = $u; $_SESSION['csrf'] = bin2hex(random_bytes(16));
  json_out(['ok' => true, 'admin' => $u, 'csrf' => $_SESSION['csrf']]);

case 'login':
  if (!rate_ok('login:' . client_ip(), 10, 900)) fail('rate_limited', 429);
  $r = q('SELECT * FROM admins WHERE username=?', [$str('username', 40)])->fetch();
  if (!$r || !password_verify((string)($b['password'] ?? ''), $r['pass_hash'])) fail('bad_login', 401);
  session_regenerate_id(true); $_SESSION['admin'] = $r['username']; $_SESSION['csrf'] = bin2hex(random_bytes(16));
  json_out(['ok' => true, 'admin' => $r['username'], 'csrf' => $_SESSION['csrf']]);
}

if (!$admin) fail('auth', 401);

switch ($a) {
case 'logout':
  $_SESSION = []; session_destroy(); json_out(['ok' => true]);

case 'stats':
  $now = time();
  json_out(['ok' => true,
    'codes' => (int)q('SELECT COUNT(*) FROM codes')->fetchColumn(),
    'active' => (int)q("SELECT COUNT(*) FROM devices WHERE status='active' AND (expires_at IS NULL OR expires_at>?)", [$now])->fetchColumn(),
    'expired' => (int)q("SELECT COUNT(*) FROM devices WHERE status='expired' OR (expires_at IS NOT NULL AND expires_at<=?)", [$now])->fetchColumn(),
    'blocked' => (int)q("SELECT COUNT(*) FROM devices WHERE status='blocked'")->fetchColumn(),
    'online' => (int)q('SELECT COUNT(*) FROM devices WHERE last_seen>?', [$now - 86400])->fetchColumn(),
    'recent' => ints(q('SELECT d.id,d.device_id,d.name,d.status,d.last_seen,d.ip,c.name AS code_name,c.code FROM devices d LEFT JOIN codes c ON c.id=d.code_id WHERE d.last_seen IS NOT NULL ORDER BY d.last_seen DESC LIMIT 8')->fetchAll())]);

case 'codes':
  $like = '%' . ($_GET['q'] ?? '') . '%';
  json_out(['ok' => true, 'items' => ints(q("SELECT c.*, (SELECT COUNT(*) FROM devices d WHERE d.code_id=c.id AND d.status!='blocked') AS used FROM codes c WHERE c.name LIKE ? OR c.code LIKE ? OR IFNULL(c.device_id,'') LIKE ? ORDER BY c.id DESC LIMIT 500", [$like, $like, $like])->fetchAll())]);

case 'code_gen':
  $len = ((int)($b['len'] ?? 5)) === 6 ? 6 : 5;
  for ($i = 0; $i < 50; $i++) {
    $c = (string)random_int($len === 5 ? 10000 : 100000, $len === 5 ? 99999 : 999999);
    if (!q('SELECT 1 FROM codes WHERE code=?', [$c])->fetchColumn()) json_out(['ok' => true, 'code' => $c]);
  }
  fail('no_free_code');

case 'code_save':
  $id = (int)($b['id'] ?? 0);
  $code = preg_replace('/\D/', '', $str('code', 6));
  $type = ($b['type'] ?? '') === 'device' ? 'device' : 'general';
  $source = ($b['source'] ?? '') === 'xtream' ? 'xtream' : 'm3u';
  $devId = strtoupper($str('device_id', 64));
  $m3u = $str('m3u_url', 2000); $xs = $str('xt_server', 500);
  if (!preg_match('/^\d{5,6}$/', $code)) fail('bad_code');
  if (q('SELECT 1 FROM codes WHERE code=? AND id!=?', [$code, $id])->fetchColumn()) fail('code_taken');
  if ($type === 'device' && !valid_device_id($devId)) fail('bad_device');
  if ($source === 'm3u' && ($m3u === '' || !$url_ok($m3u))) fail('bad_url');
  if ($source === 'xtream' && ($xs === '' || !$url_ok($xs) || $str('xt_user') === '' || $str('xt_pass') === '')) fail('bad_xtream');
  $v = [$str('name', 80), $code, $type, max(1, min(9999, (int)($b['max_devices'] ?? 1))), $type === 'device' ? $devId : null, $source,
        $source === 'm3u' ? $m3u : null, $source === 'xtream' ? $xs : null, $source === 'xtream' ? $str('xt_user', 200) : null, $source === 'xtream' ? $str('xt_pass', 200) : null,
        $ts('expires_at'), ($b['status'] ?? '') === 'blocked' ? 'blocked' : 'active', empty($b['block_vpn']) ? 0 : 1, $str('note', 500)];
  if ($id) q('UPDATE codes SET name=?,code=?,type=?,max_devices=?,device_id=?,source=?,m3u_url=?,xt_server=?,xt_user=?,xt_pass=?,expires_at=?,status=?,block_vpn=?,note=? WHERE id=?', [...$v, $id]);
  else { q('INSERT INTO codes(name,code,type,max_devices,device_id,source,m3u_url,xt_server,xt_user,xt_pass,expires_at,status,block_vpn,note,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)', [...$v, time()]); $id = (int)db()->lastInsertId(); }
  json_out(['ok' => true, 'id' => $id]);

case 'code_delete':
  q('DELETE FROM codes WHERE id=?', [(int)($b['id'] ?? 0)]); json_out(['ok' => true]);

case 'devices':
  $like = '%' . ($_GET['q'] ?? '') . '%';
  $cid = (int)($_GET['code_id'] ?? 0);
  json_out(['ok' => true, 'items' => ints(q('SELECT d.id,d.device_id,d.name,d.code_id,d.status,d.custom_url,d.block_vpn,d.expires_at,d.ip,d.user_agent,d.last_seen,d.activated_at,d.created_at,(d.token IS NOT NULL) AS signed_in,c.name AS code_name,c.code FROM devices d LEFT JOIN codes c ON c.id=d.code_id WHERE (d.name LIKE ? OR d.device_id LIKE ? OR IFNULL(c.code,\'\') LIKE ?)' . ($cid ? ' AND d.code_id=' . $cid : '') . ' ORDER BY d.id DESC LIMIT 1000', [$like, $like, $like])->fetchAll())]);

case 'device_save':
  $id = (int)($b['id'] ?? 0);
  $devId = strtoupper($str('device_id', 64)); $url = $str('custom_url', 2000);
  $status = in_array($b['status'] ?? '', ['active', 'expired', 'blocked'], true) ? $b['status'] : 'active';
  $cid = (int)($b['code_id'] ?? 0) ?: null;
  if (!valid_device_id($devId)) fail('bad_device');
  if (!$url_ok($url)) fail('bad_url');
  if (q('SELECT 1 FROM devices WHERE device_id=? AND id!=?', [$devId, $id])->fetchColumn()) fail('device_taken');
  if ($cid && !q('SELECT 1 FROM codes WHERE id=?', [$cid])->fetchColumn()) fail('bad_code');
  $v = [$str('name', 80), $devId, $cid, $status, $url ?: null, empty($b['block_vpn']) ? 0 : 1, $ts('expires_at')];
  if ($id) q('UPDATE devices SET name=?,device_id=?,code_id=?,status=?,custom_url=?,block_vpn=?,expires_at=? WHERE id=?', [...$v, $id]);
  else { q('INSERT INTO devices(name,device_id,code_id,status,custom_url,block_vpn,expires_at,created_at) VALUES(?,?,?,?,?,?,?,?)', [...$v, time()]); $id = (int)db()->lastInsertId(); }
  json_out(['ok' => true, 'id' => $id]);

case 'device_status':
  $s = in_array($b['status'] ?? '', ['active', 'expired', 'blocked'], true) ? $b['status'] : 'active';
  q('UPDATE devices SET status=? WHERE id=?', [$s, (int)($b['id'] ?? 0)]); json_out(['ok' => true]);

case 'device_signout':
  q('UPDATE devices SET token=NULL WHERE id=?', [(int)($b['id'] ?? 0)]); json_out(['ok' => true]);

case 'device_delete':
  q('DELETE FROM devices WHERE id=?', [(int)($b['id'] ?? 0)]); json_out(['ok' => true]);

case 'settings':
  json_out(['ok' => true, 'announcement' => setting('announcement'), 'support' => setting('support'), 'admin' => $admin]);

case 'settings_save':
  foreach (['announcement', 'support'] as $k) q('INSERT OR REPLACE INTO settings(k,v) VALUES(?,?)', [$k, $str($k, 1000)]);
  json_out(['ok' => true]);

case 'password':
  $r = q('SELECT * FROM admins WHERE username=?', [$admin])->fetch();
  if (!$r || !password_verify((string)($b['current'] ?? ''), $r['pass_hash'])) fail('bad_login', 401);
  if (strlen((string)($b['new'] ?? '')) < 8) fail('weak_password');
  q('UPDATE admins SET pass_hash=? WHERE id=?', [password_hash((string)$b['new'], PASSWORD_DEFAULT), $r['id']]);
  json_out(['ok' => true]);
}
fail('unknown_action', 404);
