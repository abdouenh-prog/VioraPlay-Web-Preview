<?php
// The customer page (/my): a customer makes their own code with their own playlist (M3U link or Xtream login),
// then signs in to the app with that code. The panel sees these codes on their own page ("Customer codes")
// and can switch the whole feature off, block or delete any of them.
// POST {action: info|create|view|update|signout|delete, ...}
require __DIR__ . '/lib.php';
cors();
if ($_SERVER['REQUEST_METHOD'] !== 'POST') fail('method', 405);
$b = body();
$c = cfg();
$ip = client_ip();
$action = (string)($b['action'] ?? '');
$s = function ($k, $max = 500) use ($b) { return mb_substr(trim((string)($b[$k] ?? '')), 0, $max); };

if ($action === 'info') json_out(['ok' => true, 'on' => $c['cust_on'] === '1', 'paid' => $c['cust_paid'] === '1', 'devices' => max(1, (int)$c['cust_devices']),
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
/** The customer's own code, checked with its PIN (5 wrong tries per 15 minutes per address and per code). */
$own = function () use ($b, $ip) {
  $code = preg_replace('/\D/', '', (string)($b['code'] ?? ''));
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
    'status' => $r['status'], 'used' => $used, 'max' => (int)$r['max_devices'], 'created_at' => (int)$r['created_at'], 'has_pin' => !empty($r['pin_hash']), 'last_seen' => $last ?: null];
};

switch ($action) {
case 'create':
  if (empty($b['agree'])) fail('agree');
  $pin = preg_replace('/\D/', '', (string)($b['pin'] ?? ''));
  if ($pin !== '' && !preg_match('/^\d{4}$/', $pin)) fail('bad_pin'); // optional: only needed to come back and change the link
  $name = $s('name', 60);
  [$src, $m3u, $xs, $xu, $xp] = $playlist();
  $per = max(1, (int)$c['cust_per_day']);
  if (!rate_ok('mynew:' . $ip, $per, 86400) || !rate_ok('mynew:all', 500, 3600)) fail('rate_limited', 429);
  $code = '';
  for ($i = 0; $i < 60 && $code === ''; $i++) { $t = (string)random_int(100000, 999999); if (!q('SELECT 1 FROM codes WHERE code=?', [$t])->fetchColumn()) $code = $t; }
  if ($code === '') fail('server', 500);
  q("INSERT INTO codes(name,code,type,max_devices,source,m3u_url,xt_server,xt_user,xt_pass,status,created_at,created_by,origin,pin_hash,owner_ip) VALUES(?,?,'general',?,?,?,?,?,?,?,?,'customer','customer',?,?)",
    [$name, $code, max(1, min(20, (int)$c['cust_devices'])), $src, $m3u, $xs, $xu, $xp, $c['cust_paid'] === '1' ? 'pending' : 'active', time(), $pin === '' ? null : password_hash($pin, PASSWORD_DEFAULT), $ip]);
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
