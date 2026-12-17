<?php
declare(strict_types=1);
require __DIR__ . '/config.php';

function db(): PDO {
  static $pdo = null;
  if ($pdo) return $pdo;
  $dir = dirname(DB_PATH);
  if (!is_dir($dir)) mkdir($dir, 0770, true);
  $pdo = new PDO('sqlite:' . DB_PATH, null, null, [PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION, PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC]);
  $pdo->exec('PRAGMA journal_mode=DELETE; PRAGMA foreign_keys=ON; PRAGMA busy_timeout=5000;');
  $pdo->exec(<<<SQL
CREATE TABLE IF NOT EXISTS admins(id INTEGER PRIMARY KEY, username TEXT UNIQUE NOT NULL, pass_hash TEXT NOT NULL, created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS codes(
  id INTEGER PRIMARY KEY, name TEXT NOT NULL DEFAULT '', code TEXT UNIQUE NOT NULL,
  type TEXT NOT NULL DEFAULT 'general', max_devices INTEGER NOT NULL DEFAULT 1, device_id TEXT,
  source TEXT NOT NULL DEFAULT 'm3u', m3u_url TEXT, xt_server TEXT, xt_user TEXT, xt_pass TEXT,
  expires_at INTEGER, status TEXT NOT NULL DEFAULT 'active', block_vpn INTEGER NOT NULL DEFAULT 0,
  note TEXT, created_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS devices(
  id INTEGER PRIMARY KEY, device_id TEXT UNIQUE NOT NULL, name TEXT NOT NULL DEFAULT '',
  code_id INTEGER REFERENCES codes(id) ON DELETE SET NULL, status TEXT NOT NULL DEFAULT 'active',
  custom_url TEXT, block_vpn INTEGER NOT NULL DEFAULT 0, expires_at INTEGER, token TEXT,
  ip TEXT, user_agent TEXT, last_seen INTEGER, activated_at INTEGER, created_at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS devices_code ON devices(code_id);
CREATE UNIQUE INDEX IF NOT EXISTS devices_token ON devices(token);
CREATE TABLE IF NOT EXISTS settings(k TEXT PRIMARY KEY, v TEXT);
CREATE TABLE IF NOT EXISTS hits(k TEXT NOT NULL, at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS hits_k ON hits(k, at);
CREATE TABLE IF NOT EXISTS vpn_cache(ip TEXT PRIMARY KEY, vpn INTEGER NOT NULL, at INTEGER NOT NULL);
SQL);
  return $pdo;
}

/* Older PHP (<8.1) returns every SQLite value as a string: cast the numeric columns back. */
function ints(array $rows): array {
  $k = ['id','max_devices','used','expires_at','block_vpn','code_id','last_seen','activated_at','created_at','signed_in'];
  foreach ($rows as &$r) foreach ($k as $c) if (isset($r[$c]) && is_numeric($r[$c])) $r[$c] = (int)$r[$c];
  return $rows;
}

function q(string $sql, array $p = []): PDOStatement { $s = db()->prepare($sql); $s->execute($p); return $s; }
function setting(string $k, string $d = ''): string { $r = q('SELECT v FROM settings WHERE k=?', [$k])->fetchColumn(); return $r === false ? $d : (string)$r; }

function json_out($data, int $status = 200): void {
  http_response_code($status);
  header('Content-Type: application/json; charset=utf-8');
  header('Cache-Control: no-store');
  echo json_encode($data, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
  exit;
}
function fail(string $error, int $status = 400): void { json_out(['ok' => false, 'error' => $error], $status); }

function body(): array {
  $raw = file_get_contents('php://input') ?: '';
  $j = json_decode($raw, true);
  return is_array($j) ? $j : $_POST;
}

function cors(): void {
  $origin = $_SERVER['HTTP_ORIGIN'] ?? '';
  if (in_array('*', ALLOWED_ORIGINS, true)) header('Access-Control-Allow-Origin: *');
  elseif ($origin && in_array($origin, ALLOWED_ORIGINS, true)) { header('Access-Control-Allow-Origin: ' . $origin); header('Vary: Origin'); }
  header('Access-Control-Allow-Methods: GET, POST, OPTIONS');
  header('Access-Control-Allow-Headers: Content-Type');
  header('Access-Control-Max-Age: 86400');
  if (($_SERVER['REQUEST_METHOD'] ?? '') === 'OPTIONS') { http_response_code(204); exit; }
}

function client_ip(): string { return $_SERVER['REMOTE_ADDR'] ?? '0.0.0.0'; }

/** Returns false when $key has been seen $max times in the last $window seconds. */
function rate_ok(string $key, int $max, int $window): bool {
  $now = time();
  q('DELETE FROM hits WHERE at < ?', [$now - 86400]);
  $n = (int)q('SELECT COUNT(*) FROM hits WHERE k=? AND at>=?', [$key, $now - $window])->fetchColumn();
  if ($n >= $max) return false;
  q('INSERT INTO hits(k,at) VALUES(?,?)', [$key, $now]);
  return true;
}

/** True when the IP looks like a VPN, proxy or data centre. Fails open. */
function is_vpn(string $ip): bool {
  if (!VPN_CHECK || !filter_var($ip, FILTER_VALIDATE_IP, FILTER_FLAG_NO_PRIV_RANGE | FILTER_FLAG_NO_RES_RANGE)) return false;
  $c = q('SELECT vpn FROM vpn_cache WHERE ip=? AND at>?', [$ip, time() - 86400])->fetchColumn();
  if ($c !== false) return (bool)$c;
  $ch = curl_init('http://ip-api.com/json/' . rawurlencode($ip) . '?fields=status,proxy,hosting');
  curl_setopt_array($ch, [CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 3, CURLOPT_CONNECTTIMEOUT => 2]);
  $r = json_decode((string)curl_exec($ch), true);
  curl_close($ch);
  if (!is_array($r) || ($r['status'] ?? '') !== 'success') return false;
  $vpn = !empty($r['proxy']) || !empty($r['hosting']);
  q('INSERT OR REPLACE INTO vpn_cache(ip,vpn,at) VALUES(?,?,?)', [$ip, (int)$vpn, time()]);
  return $vpn;
}

function valid_device_id(string $id): bool { return (bool)preg_match('/^[A-Za-z0-9-]{6,64}$/', $id); }

/** The playlist URL a device should load. */
function playlist_url(array $device, ?array $code): string {
  if (!empty($device['custom_url'])) return $device['custom_url'];
  if (!$code) return '';
  if ($code['source'] === 'xtream') {
    return rtrim((string)$code['xt_server'], '/') . '/get.php?' . http_build_query(['username' => $code['xt_user'], 'password' => $code['xt_pass'], 'type' => 'm3u_plus', 'output' => 'm3u8']);
  }
  return (string)$code['m3u_url'];
}

/** Checks a device (and its code) may watch right now. Returns [ok, error, device, code]. */
function access_state(array $device): array {
  $code = $device['code_id'] ? q('SELECT * FROM codes WHERE id=?', [$device['code_id']])->fetch() : null;
  $now = time();
  if ($device['status'] === 'blocked') return [false, 'device_blocked', $device, $code];
  if ($device['status'] === 'expired' || ($device['expires_at'] && $device['expires_at'] < $now)) return [false, 'device_expired', $device, $code];
  if ($code) {
    if ($code['status'] === 'blocked') return [false, 'code_blocked', $device, $code];
    if ($code['expires_at'] && $code['expires_at'] < $now) return [false, 'code_expired', $device, $code];
  }
  if (!$code && empty($device['custom_url'])) return [false, 'no_playlist', $device, $code];
  if ((($code['block_vpn'] ?? 0) || $device['block_vpn']) && is_vpn(client_ip())) return [false, 'vpn_blocked', $device, $code];
  return [true, '', $device, $code];
}

function expiry_of(array $device, ?array $code): ?int {
  $e = array_filter([$device['expires_at'] ?? null, $code['expires_at'] ?? null]);
  return $e ? (int)min($e) : null;
}

function account_payload(array $device, ?array $code): array {
  return [
    'ok' => true,
    'token' => $device['token'],
    'name' => $code['name'] ?? $device['name'],
    'expires_at' => expiry_of($device, $code),
    'announcement' => setting('announcement'),
    'support' => setting('support'),
  ];
}

function device_by_token(string $token, string $deviceId): ?array {
  if (strlen($token) < 32) return null;
  $d = q('SELECT * FROM devices WHERE token=? AND device_id=?', [$token, $deviceId])->fetch();
  return $d ?: null;
}
