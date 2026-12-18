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
CREATE TABLE IF NOT EXISTS logs(id INTEGER PRIMARY KEY, at INTEGER NOT NULL, admin TEXT NOT NULL DEFAULT '', action TEXT NOT NULL, detail TEXT, ip TEXT);
CREATE INDEX IF NOT EXISTS logs_at ON logs(at);
CREATE TABLE IF NOT EXISTS feedback(id INTEGER PRIMARY KEY, device_id TEXT NOT NULL, device_name TEXT, code_id INTEGER, message TEXT NOT NULL, app_version TEXT, ip TEXT, is_read INTEGER NOT NULL DEFAULT 0, at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS notifications(id INTEGER PRIMARY KEY, title TEXT NOT NULL, body TEXT, image TEXT, link TEXT, target TEXT NOT NULL DEFAULT 'all', target_id TEXT, pushed INTEGER NOT NULL DEFAULT 0, admin TEXT, at INTEGER NOT NULL, expires_at INTEGER);
CREATE TABLE IF NOT EXISTS tmdb_cache(k TEXT PRIMARY KEY, v TEXT NOT NULL, at INTEGER NOT NULL);
SQL);
  migrate($pdo);
  return $pdo;
}

/** Adds columns that newer versions need to a database made by an older version. */
function migrate(PDO $pdo): void {
  $want = [
    'admins' => ['role' => "TEXT NOT NULL DEFAULT 'super'", 'email' => 'TEXT', 'status' => "TEXT NOT NULL DEFAULT 'active'", 'last_login' => 'INTEGER'],
    'codes' => ['created_by' => 'TEXT', 'ad_free' => 'INTEGER NOT NULL DEFAULT 0'],
    'devices' => ['created_by' => 'TEXT', 'app_version' => 'TEXT', 'platform' => 'TEXT'],
    'feedback' => ['reply' => 'TEXT', 'reply_at' => 'INTEGER', 'reply_by' => 'TEXT'],
  ];
  foreach ($want as $table => $cols) {
    $have = array_column($pdo->query("PRAGMA table_info($table)")->fetchAll(PDO::FETCH_ASSOC), 'name');
    foreach ($cols as $c => $def) if (!in_array($c, $have, true)) $pdo->exec("ALTER TABLE $table ADD COLUMN $c $def");
  }
}

/* Older PHP (<8.1) returns every SQLite value as a string: cast the numeric columns back. */
function ints(array $rows): array {
  $k = ['id','max_devices','used','expires_at','block_vpn','code_id','last_seen','activated_at','created_at','signed_in','ad_free','is_read','at','pushed','last_login','online','eff_expires','reply_at'];
  foreach ($rows as &$r) foreach ($k as $c) if (isset($r[$c]) && is_numeric($r[$c])) $r[$c] = (int)$r[$c];
  return $rows;
}

function q(string $sql, array $p = []): PDOStatement { $s = db()->prepare($sql); $s->execute($p); return $s; }
function setting(string $k, string $d = ''): string { $r = q('SELECT v FROM settings WHERE k=?', [$k])->fetchColumn(); return $r === false ? $d : (string)$r; }
function setting_set(string $k, string $v): void { q('INSERT OR REPLACE INTO settings(k,v) VALUES(?,?)', [$k, $v]); }

/** Every panel setting with its default. JSON-valued keys are listed in JSON_SETTINGS. */
const JSON_SETTINGS = ['ads', 'local_channels', 'slider'];
function defaults(): array {
  return [
    'app_name' => 'VioraPlay', 'app_version' => '3.0', 'support' => '', 'purchase_url' => '', 'announcement' => '',
    'privacy_mode' => 'text', 'privacy_text' => '', 'privacy_url' => '',
    'default_url' => '', 'allow_device_activation' => '1', 'show_demo' => '1', 'trial_days' => '3',
    'vpn_check' => VPN_CHECK ? '1' : '0', 'vpn_all' => '0', 'act_limit' => (string)ACTIVATE_LIMIT, 'ip_block' => '', 'online_window' => '300',
    'tmdb_key' => '', 'onesignal_app_id' => '', 'onesignal_key' => '',
    'ads' => [
      'enabled' => 0, 'audience' => 'all', 'banner' => 1, 'interstitial' => 1,
      'order' => ['admob', 'unity', 'applovin', 'facebook', 'house'],
      'networks' => [
        'admob' => ['on' => 0, 'app_id' => '', 'banner' => '', 'interstitial' => '', 'rewarded' => ''],
        'unity' => ['on' => 0, 'app_id' => '', 'banner' => '', 'interstitial' => '', 'rewarded' => ''],
        'applovin' => ['on' => 0, 'app_id' => '', 'banner' => '', 'interstitial' => '', 'rewarded' => ''],
        'facebook' => ['on' => 0, 'app_id' => '', 'banner' => '', 'interstitial' => '', 'rewarded' => ''],
        'house' => ['on' => 1],
      ],
      'house' => [],
      'placements' => ['open' => 1, 'channel' => 1, 'vod' => 1, 'episode' => 0],
      'first_delay' => 60, 'interval' => 10, 'max_count' => 3, 'period' => 60, 'duration' => 15, 'skip_after' => 5,
      'hours_from' => '', 'hours_to' => '',
    ],
    'local_channels' => [],
    'slider' => ['enabled' => 1, 'source' => 'mix', 'interval' => 6, 'auto_count' => 5, 'slides' => []],
  ];
}
function cfg(): array {
  static $c = null;
  if ($c !== null) return $c;
  $c = defaults();
  foreach (q('SELECT k, v FROM settings')->fetchAll() as $r) {
    if (!array_key_exists($r['k'], $c)) continue;
    if (in_array($r['k'], JSON_SETTINGS, true)) { $j = json_decode((string)$r['v'], true); if (is_array($j)) $c[$r['k']] = $r['k'] === 'ads' ? array_replace_recursive($c['ads'], $j) : ($r['k'] === 'slider' ? array_replace($c['slider'], $j) : $j); }
    else $c[$r['k']] = (string)$r['v'];
  }
  if (isset($c['ads']['order']) && is_array($c['ads']['order'])) $c['ads']['order'] = array_values(array_unique(array_merge(array_intersect($c['ads']['order'], array_keys($c['ads']['networks'])), array_keys($c['ads']['networks']))));
  return $c;
}
function cfg_int(string $k): int { return (int)(cfg()[$k] ?? 0); }

function log_action(string $admin, string $action, string $detail = ''): void {
  q('INSERT INTO logs(at,admin,action,detail,ip) VALUES(?,?,?,?,?)', [time(), $admin, $action, mb_substr($detail, 0, 300), client_ip()]);
  if (mt_rand(1, 50) === 1) q('DELETE FROM logs WHERE at<?', [time() - 180 * 86400]);
}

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
  if (cfg()['vpn_check'] !== '1' || !filter_var($ip, FILTER_VALIDATE_IP, FILTER_FLAG_NO_PRIV_RANGE | FILTER_FLAG_NO_RES_RANGE)) return false;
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

function ip_blocked(string $ip): bool {
  foreach (preg_split('/[\s,]+/', (string)cfg()['ip_block']) as $x) if ($x !== '' && ($x === $ip || (substr($x, -1) === '*' && strpos($ip, rtrim($x, '*')) === 0))) return true;
  return false;
}

function valid_device_id(string $id): bool { return (bool)preg_match('/^[A-Za-z0-9-]{6,64}$/', $id); }

/** The playlist URL a device should load. */
function playlist_url(array $device, ?array $code): string {
  if (!empty($device['custom_url'])) return $device['custom_url'];
  if (!$code) return (string)cfg()['default_url'];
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
  if (!$code && empty($device['custom_url']) && cfg()['default_url'] === '') return [false, 'no_playlist', $device, $code];
  if ((cfg()['vpn_all'] === '1' || ($code['block_vpn'] ?? 0) || $device['block_vpn']) && is_vpn(client_ip())) return [false, 'vpn_blocked', $device, $code];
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
    'ad_free' => (int)($code['ad_free'] ?? 0),
    'code_id' => (int)($code['id'] ?? 0),
  ];
}

/** Settings the app may see: no secrets, only what it needs to draw itself, show ads and messages. */
function app_config(?array $device, ?array $code): array {
  $c = cfg(); $a = $c['ads'];
  $nets = [];
  foreach ($a['order'] as $n) {
    $x = $a['networks'][$n] ?? null;
    if (!$x || empty($x['on'])) continue;
    $nets[] = $n === 'house' ? ['net' => 'house'] : ['net' => $n, 'app_id' => $x['app_id'], 'banner' => $x['banner'], 'interstitial' => $x['interstitial'], 'rewarded' => $x['rewarded']];
  }
  // audience 'all': everyone except devices on an ad-free code; 'demo': only people using the free demo (not activated).
  $showAds = !empty($a['enabled']) && !($code['ad_free'] ?? 0) && ($a['audience'] !== 'demo' || !$device);
  $notes = [];
  $now = time();
  $rows = q("SELECT id,title,body,image,link,at FROM notifications WHERE (expires_at IS NULL OR expires_at>?) AND (target='all' OR (target='device' AND target_id=?) OR (target='code' AND target_id=?)) ORDER BY id DESC LIMIT 20",
    [$now, (string)($device['device_id'] ?? '-'), (string)($code['id'] ?? '-')])->fetchAll();
  foreach ($rows as $r) $notes[] = ['id' => (int)$r['id'], 'title' => $r['title'], 'body' => $r['body'], 'image' => $r['image'], 'link' => $r['link'], 'at' => (int)$r['at']];
  return [
    'app_name' => $c['app_name'], 'support' => $c['support'], 'purchase_url' => $c['purchase_url'], 'announcement' => $c['announcement'],
    'privacy' => $c['privacy_mode'] === 'url' ? ['url' => $c['privacy_url']] : ['text' => $c['privacy_text']],
    'show_demo' => $c['show_demo'] === '1', 'allow_device_activation' => $c['allow_device_activation'] === '1',
    'tmdb' => $c['tmdb_key'] !== '', 'onesignal_app_id' => $c['onesignal_app_id'],
    'local_channels' => array_values(array_filter($c['local_channels'], function ($x) { return !empty($x['url']) && empty($x['off']); })),
    'ads' => $showAds && $nets ? [
      'networks' => $nets, 'house' => array_values(array_filter($a['house'], function ($h) { return !empty($h['img']) && empty($h['off']); })),
      'banner' => (int)$a['banner'], 'interstitial' => (int)$a['interstitial'], 'placements' => $a['placements'],
      'first_delay' => (int)$a['first_delay'], 'interval' => (int)$a['interval'], 'max_count' => (int)$a['max_count'], 'period' => (int)$a['period'],
      'duration' => (int)$a['duration'], 'skip_after' => (int)$a['skip_after'], 'hours_from' => $a['hours_from'], 'hours_to' => $a['hours_to'],
    ] : null,
    'slider' => [
      'enabled' => !empty($c['slider']['enabled']), 'source' => (string)$c['slider']['source'], 'interval' => (int)$c['slider']['interval'], 'auto_count' => (int)$c['slider']['auto_count'],
      'slides' => array_values(array_filter((array)$c['slider']['slides'], function ($x) { return !empty($x['img']) && empty($x['off']); })),
    ],
    'notifications' => $notes,
    'replies' => $device ? array_map(function ($r) { return ['id' => (int)$r['id'], 'message' => $r['message'], 'reply' => $r['reply'], 'at' => (int)$r['reply_at']]; },
      q('SELECT id,message,reply,reply_at FROM feedback WHERE device_id=? AND reply IS NOT NULL ORDER BY reply_at DESC LIMIT 20', [$device['device_id']])->fetchAll()) : [],
  ];
}

function device_by_token(string $token, string $deviceId): ?array {
  if (strlen($token) < 32) return null;
  $d = q('SELECT * FROM devices WHERE token=? AND device_id=?', [$token, $deviceId])->fetch();
  return $d ?: null;
}
