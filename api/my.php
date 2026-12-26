<?php
// The customer page (/my): a customer makes their own code with their own playlist (M3U link or Xtream login),
// then signs in to the app with that code. The panel sees these codes on their own page ("Customer codes")
// and can switch the whole feature off, block or delete any of them.
// The page remembers each visitor's browser (a random id kept in the browser, stored here only as a hash), so a
// refresh or a later visit opens their own codes, and the panel decides how many codes one browser may make.
// A customer can also link a TV by its Device ID instead of a code: only a device nobody has activated yet.
// POST {action: info|mine|create|link|poll|view|update|signout|delete, ...}
require __DIR__ . '/lib.php';
cors();
if ($_SERVER['REQUEST_METHOD'] !== 'POST') fail('method', 405);
$b = body();
$c = cfg();
$ip = client_ip();
$action = (string)($b['action'] ?? '');
$s = function ($k, $max = 500) use ($b) { return mb_substr(trim((string)($b[$k] ?? '')), 0, $max); };

// the TV asks, while it waits on the sign-in screen, whether a customer linked it on the page
if ($action === 'poll') {
  $id = strtoupper(trim((string)($b['device_id'] ?? '')));
  if (!valid_device_id($id) || !rate_ok('mypoll:' . $ip, 3000, 3600)) json_out(['ok' => true, 'linked' => false]);
  $l = $c['cust_on'] === '1' && q("SELECT 1 FROM devices d JOIN codes c ON c.id=d.code_id WHERE d.device_id=? AND d.token IS NULL AND d.status='active' AND c.origin='customer' AND c.type='device' AND c.status='active'", [$id])->fetchColumn();
  json_out(['ok' => true, 'linked' => (bool)$l]);
}
// the visitor's browser: 32 random hex characters made by the page, kept here only as a hash
$bidRaw = strtolower(trim((string)($b['bid'] ?? '')));
$bid = preg_match('/^[a-f0-9]{32}$/', $bidRaw) ? hash('sha256', 'mybid|' . $bidRaw) : '';
$per = max(1, min(20, (int)$c['cust_per_browser']));
if ($action === 'info') json_out(['ok' => true, 'on' => $c['cust_on'] === '1', 'paid' => $c['cust_paid'] === '1', 'devices' => max(1, (int)$c['cust_devices']), 'per' => $per,
  'name' => $c['app_name'], 'support' => setting('support')]);
if ($c['cust_on'] !== '1') fail('closed', 403);
if (ip_blocked($ip)) fail('ip_blocked', 403);

/** The playlist the customer typed: [source, m3u_url, xt_server, xt_user, xt_pass]; refused when it cannot be a public address. */
$playlist = function () use ($b, $s) {
  $src = ($b['source'] ?? '') === 'xtream' ? 'xtream' : 'm3u';
  if ($src === 'm3u') {
    $u = $s('m3u_url', 2000);
    if (!preg_match('~^https?://[^\s/?#]+[^\s]*$~i', $u)) fail('bad_url');
    $host = (string)parse_url($u, PHP_URL_HOST);
    if ($host === '' || host_public_ip($host) === '') fail('bad_host');
    return ['m3u', $u, null, null, null];
  }
  $srv = rtrim($s('xt_server', 300), '/');
  if ($srv !== '' && !preg_match('#^https?://#i', $srv)) $srv = 'http://' . $srv;
  if (!preg_match('~^https?://[^\s/?#]+$~i', $srv)) fail('bad_xtream');
  $user = $s('xt_user', 200); $pass = $s('xt_pass', 200);
  if ($user === '' || $pass === '') fail('bad_xtream');
  if (host_public_ip((string)parse_url($srv, PHP_URL_HOST)) === '') fail('bad_host');
  return ['xtream', null, $srv, $user, $pass];
};
/** The customer's own code: made in this browser, or checked with its PIN (limited wrong tries per address and per code). */
$own = function () use ($b, $ip, $bid) {
  $code = preg_replace('/\D/', '', (string)($b['code'] ?? ''));
  if ($bid !== '' && preg_match('/^\d{6}$/', $code)) {
    $r = q("SELECT * FROM codes WHERE code=? AND origin='customer' AND owner_bid=?", [$code, $bid])->fetch();
    if ($r) return $r;
  }
  $pin = preg_replace('/\D/', '', (string)($b['pin'] ?? ''));
  if (!rate_ok('mypin:' . $ip, 20, 900) || !rate_ok('mypinc:' . $code, 10, 900)) fail('rate_limited', 429);
  $r = preg_match('/^\d{6}$/', $code) && preg_match('/^\d{4}$/', $pin) ? q("SELECT * FROM codes WHERE code=? AND origin='customer'", [$code])->fetch() : null;
  if (!$r || empty($r['pin_hash']) || !password_verify($pin, (string)$r['pin_hash'])) fail('wrong_pin', 403);
  return $r;
};
$view = function (array $r) {
  $u = $r['source'] === 'xtream' ? (string)$r['xt_server'] : (string)$r['m3u_url'];
  $host = (string)parse_url($u, PHP_URL_HOST) . (($p = parse_url($u, PHP_URL_PORT)) ? ':' . $p : '');
  $used = (int)q("SELECT COUNT(*) FROM devices WHERE code_id=? AND status!='blocked'", [$r['id']])->fetchColumn();
  $last = (int)q('SELECT MAX(last_seen) FROM devices WHERE code_id=?', [$r['id']])->fetchColumn();
  return ['ok' => true, 'code' => $r['code'], 'name' => $r['name'], 'source' => $r['source'], 'host' => $host, 'user' => $r['source'] === 'xtream' ? (string)$r['xt_user'] : '',
    'kind' => $r['type'] === 'device' ? 'device' : 'code', 'device_id' => $r['type'] === 'device' ? (string)$r['device_id'] : '',
    'status' => $r['status'], 'used' => $used, 'max' => (int)$r['max_devices'], 'created_at' => (int)$r['created_at'], 'has_pin' => !empty($r['pin_hash']), 'last_seen' => $last ?: null];
};

$mine = function () use ($bid) { return $bid === '' ? [] : q("SELECT * FROM codes WHERE origin='customer' AND owner_bid=? ORDER BY id DESC", [$bid])->fetchAll(); };
/** Checks shared by a new code and a new device link: agreement, PIN, playlist, the browser's allowance. */
$fresh = function () use ($b, $s, $playlist, $bid, $per, $ip) {
  if ($bid === '') fail('bad_browser');
  if (empty($b['agree'])) fail('agree');
  $pin = preg_replace('/\D/', '', (string)($b['pin'] ?? ''));
  if (!preg_match('/^\d{4}$/', $pin)) fail('bad_pin');
  $pl = $playlist();
  if ((int)q("SELECT COUNT(*) FROM codes WHERE origin='customer' AND owner_bid=?", [$bid])->fetchColumn() >= $per) fail('limit', 403);
  // only against floods of automated requests; the real allowance is per browser, set in the panel
  if (!rate_ok('mynew:' . $ip, 30, 3600) || !rate_ok('mynew:all', 500, 3600)) fail('rate_limited', 429);
  return [$s('name', 60), $pin, $pl];
};
$newCode = function () {
  for ($i = 0; $i < 60; $i++) { $t = (string)random_int(100000, 999999); if (!q('SELECT 1 FROM codes WHERE code=?', [$t])->fetchColumn()) return $t; }
  fail('server', 500);
};

switch ($action) {
case 'mine':
  json_out(['ok' => true, 'items' => array_map($view, $mine()), 'per' => $per]);

case 'link':
  $dev = strtoupper(trim((string)($b['device_id'] ?? '')));
  if (!preg_match('/^[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}$/', $dev)) fail('bad_device');
  [$name, $pin, [$src, $m3u, $xs, $xu, $xp]] = $fresh();
  // a device someone already activated (a code, a trial, a line from the seller) cannot be taken over from here
  $d = q('SELECT * FROM devices WHERE device_id=?', [$dev])->fetch();
  if ($d && ($d['code_id'] || !empty($d['custom_url']) || !empty($d['token']) || $d['status'] === 'blocked')) fail('device_taken', 409);
  $code = $newCode();
  q("INSERT INTO codes(name,code,type,device_id,max_devices,source,m3u_url,xt_server,xt_user,xt_pass,status,created_at,created_by,origin,pin_hash,owner_ip,owner_bid) VALUES(?,?,'device',?,1,?,?,?,?,?,?,?,'customer','customer',?,?,?)",
    [$name, $code, $dev, $src, $m3u, $xs, $xu, $xp, $c['cust_paid'] === '1' ? 'pending' : 'active', time(), password_hash($pin, PASSWORD_DEFAULT), $ip, $bid]);
  $cid = (int)q('SELECT id FROM codes WHERE code=?', [$code])->fetchColumn();
  if ($d) q("UPDATE devices SET code_id=?, status='active' WHERE id=?", [$cid, $d['id']]);
  else q("INSERT INTO devices(device_id,name,code_id,status,created_at,created_by) VALUES(?,?,?,'active',?,'customer')", [$dev, $name, $cid, time()]);
  json_out($view(q('SELECT * FROM codes WHERE id=?', [$cid])->fetch()));

case 'create':
  [$name, $pin, [$src, $m3u, $xs, $xu, $xp]] = $fresh();
  $code = $newCode();
  q("INSERT INTO codes(name,code,type,max_devices,source,m3u_url,xt_server,xt_user,xt_pass,status,created_at,created_by,origin,pin_hash,owner_ip,owner_bid) VALUES(?,?,'general',?,?,?,?,?,?,?,?,'customer','customer',?,?,?)",
    [$name, $code, max(1, min(20, (int)$c['cust_devices'])), $src, $m3u, $xs, $xu, $xp, $c['cust_paid'] === '1' ? 'pending' : 'active', time(), password_hash($pin, PASSWORD_DEFAULT), $ip, $bid]);
  json_out($view(q('SELECT * FROM codes WHERE code=?', [$code])->fetch()));

case 'view':
  json_out($view($own()));

case 'update':
  $r = $own();
  [$src, $m3u, $xs, $xu, $xp] = $playlist();
  $name = array_key_exists('name', $b) ? $s('name', 60) : $r['name'];
  q('UPDATE codes SET name=?,source=?,m3u_url=?,xt_server=?,xt_user=?,xt_pass=? WHERE id=?', [$name, $src, $m3u, $xs, $xu, $xp, $r['id']]);
  json_out($view(q('SELECT * FROM codes WHERE id=?', [$r['id']])->fetch()));

case 'signout':
  $r = $own();
  q("UPDATE devices SET token=NULL WHERE code_id=?", [$r['id']]);
  q("DELETE FROM devices WHERE code_id=? AND status!='blocked'", [$r['id']]);
  json_out($view($r));

case 'delete':
  $r = $own();
  q("DELETE FROM devices WHERE code_id=? AND status!='blocked'", [$r['id']]);
  q('UPDATE devices SET code_id=NULL, token=NULL WHERE code_id=?', [$r['id']]);
  q('DELETE FROM codes WHERE id=?', [$r['id']]);
  json_out(['ok' => true]);
}
fail('bad_action');
