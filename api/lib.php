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
CREATE TABLE IF NOT EXISTS trials(id INTEGER PRIMARY KEY, device_id TEXT NOT NULL, ip TEXT, phone TEXT, status TEXT NOT NULL, error TEXT, line_id TEXT, source TEXT, at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS trials_dev ON trials(device_id);
CREATE INDEX IF NOT EXISTS trials_ip ON trials(ip, at);
CREATE TABLE IF NOT EXISTS tmdb_cache(k TEXT PRIMARY KEY, v TEXT NOT NULL, at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS reports(id INTEGER PRIMARY KEY, k TEXT UNIQUE NOT NULL, kind TEXT NOT NULL, name TEXT NOT NULL, grp TEXT, url TEXT,
  cnt INTEGER NOT NULL DEFAULT 0, r_noplay INTEGER NOT NULL DEFAULT 0, r_freeze INTEGER NOT NULL DEFAULT 0, r_wrong INTEGER NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT 'open', first_at INTEGER NOT NULL, last_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS report_by(report_id INTEGER NOT NULL, device_id TEXT NOT NULL, at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS report_by_r ON report_by(report_id, device_id);
SQL);
  migrate($pdo);
  return $pdo;
}

/** The phone's maker and model as the app reports it (e.g. "Samsung Galaxy S23"); kept short and plain. */
function device_model_save(string $devId, array $b): void {
  $m = trim(preg_replace('/[\x00-\x1f<>]+/u', ' ', (string)($b['model'] ?? '')));
  if ($m !== '' && $devId !== '') q('UPDATE devices SET model=? WHERE device_id=?', [mb_substr($m, 0, 60), $devId]);
}
/** Adds columns that newer versions need to a database made by an older version. */
function migrate(PDO $pdo): void {
  $want = [
    'admins' => ['role' => "TEXT NOT NULL DEFAULT 'super'", 'email' => 'TEXT', 'status' => "TEXT NOT NULL DEFAULT 'active'", 'last_login' => 'INTEGER'],
    'codes' => ['created_by' => 'TEXT', 'ad_free' => 'INTEGER NOT NULL DEFAULT 0', 'origin' => "TEXT NOT NULL DEFAULT 'admin'", 'pin_hash' => 'TEXT', 'owner_ip' => 'TEXT', 'owner_bid' => 'TEXT'],
    'devices' => ['created_by' => 'TEXT', 'app_version' => 'TEXT', 'platform' => 'TEXT', 'fcm_token' => 'TEXT', 'model' => 'TEXT'],
    'feedback' => ['reply' => 'TEXT', 'reply_at' => 'INTEGER', 'reply_by' => 'TEXT'],
  ];
  foreach ($want as $table => $cols) {
    $have = array_column($pdo->query("PRAGMA table_info($table)")->fetchAll(PDO::FETCH_ASSOC), 'name');
    foreach ($cols as $c => $def) if (!in_array($c, $have, true)) $pdo->exec("ALTER TABLE $table ADD COLUMN $c $def");
  }  // the app was renamed: a name still at the old default follows it
  $pdo->exec("UPDATE settings SET v='VioraPlayer' WHERE k='app_name' AND v='VioraPlay'");
}

/* Older PHP (<8.1) returns every SQLite value as a string: cast the numeric columns back. */
function ints(array $rows): array {
  $k = ['id','max_devices','used','expires_at','block_vpn','code_id','last_seen','activated_at','created_at','signed_in','ad_free','is_read','at','pushed','last_login','online','eff_expires','reply_at','converted','cnt','r_noplay','r_freeze','r_wrong','first_at','last_at','devs','size'];
  foreach ($rows as &$r) foreach ($k as $c) if (isset($r[$c]) && is_numeric($r[$c])) $r[$c] = (int)$r[$c];
  return $rows;
}

function q(string $sql, array $p = []): PDOStatement { $s = db()->prepare($sql); $s->execute($p); return $s; }
function setting(string $k, string $d = ''): string { $r = q('SELECT v FROM settings WHERE k=?', [$k])->fetchColumn(); return $r === false ? $d : (string)$r; }
function setting_set(string $k, string $v): void { q('INSERT OR REPLACE INTO settings(k,v) VALUES(?,?)', [$k, $v]); }

/** Every panel setting with its default. JSON-valued keys are listed in JSON_SETTINGS. */
const JSON_SETTINGS = ['ads', 'slider', 'trial'];
function defaults(): array {
  return [
    'app_name' => 'VioraPlayer', 'app_version' => '3.0', 'support' => '', 'purchase_url' => '', 'announcement' => '',
    'privacy_mode' => 'text', 'privacy_text' => '', 'privacy_url' => '', 'about_text' => '', 'contact_text' => '',
    'default_url' => '', 'allow_device_activation' => '1', 'show_demo' => '0', 'show_own' => '0', 'show_xtream' => '0', 'cust_on' => '0', 'cust_login' => '1', 'cust_paid' => '0', 'cust_devices' => '2', 'cust_per_browser' => '1', 'cust_url' => '', 'apk_ver' => '', 'cust_per_day' => '3', 'show_code' => '1', 'stream_relay' => '1', 'season_theme' => 'none', 'season_from' => '', 'season_to' => '', 'trial_days' => '1',
    'renew_on' => '0', 'renew_days' => '5', 'renew_link' => '',
    'vpn_check' => VPN_CHECK ? '1' : '0', 'vpn_all' => '0', 'act_limit' => (string)ACTIVATE_LIMIT, 'ip_block' => '', 'online_window' => '300',
    'tmdb_key' => '', 'fcm_sa' => '',
    'ads' => [
      'enabled' => 0, 'audience' => 'all', 'banner' => 1, 'interstitial' => 1,
      'order' => ['admob', 'house'],
      'networks' => [
        'admob' => ['on' => 0, 'app_id' => '', 'banner' => '', 'interstitial' => '', 'rewarded' => ''],
        'house' => ['on' => 1],
      ],
      'house' => [],
      'placements' => ['open' => 1, 'channel' => 1, 'vod' => 1, 'episode' => 0],
      'first_delay' => 60, 'interval' => 10, 'max_count' => 3, 'period' => 60, 'duration' => 15, 'skip_after' => 5,
      'hours_from' => '', 'hours_to' => '',
    ],
    'trial' => ['enabled' => 0, 'mode' => 'api', 'api_url' => 'https://8k.online-cms.ru/api/api.php', 'api_key' => '', 'sub' => '0', 'pack' => '', 'country' => '',
                'hours' => 24, 'daily' => 5, 'ip_days' => 30, 'phone' => 0, 'guard' => 1, 'pool' => []],
    'slider' => ['enabled' => 1, 'source' => 'mix', 'interval' => 6, 'auto_count' => 5, 'slides' => []],
  ];
}
function cfg(): array {
  static $c = null;
  if ($c !== null) return $c;
  $c = defaults();
  foreach (q('SELECT k, v FROM settings')->fetchAll() as $r) {
    if (!array_key_exists($r['k'], $c)) continue;
    if (in_array($r['k'], JSON_SETTINGS, true)) { $j = json_decode((string)$r['v'], true); if (is_array($j)) $c[$r['k']] = $r['k'] === 'ads' ? array_replace_recursive($c['ads'], $j) : (in_array($r['k'], ['slider', 'trial'], true) ? array_replace($c[$r['k']], $j) : $j); }
    else $c[$r['k']] = (string)$r['v'];
  }
  $c['ads']['networks'] = array_intersect_key($c['ads']['networks'], defaults()['ads']['networks']); // networks that were removed stay out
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
    $srv = rtrim(trim((string)$code['xt_server']), '/');
    if ($srv !== '' && !preg_match('#^https?://#i', $srv)) $srv = 'http://' . $srv; // typed without http://
    return $srv . '/get.php?' . http_build_query(['username' => $code['xt_user'], 'password' => $code['xt_pass'], 'type' => 'm3u_plus', 'output' => 'm3u8']);
  }
  return (string)$code['m3u_url'];
}

/** The user agent used to ask IPTV servers: the same as the app's player, which providers accept. */
const IPTV_UA = 'VLC/3.0.20 LibVLC/3.0.20';

/** [base, user, pass] of an Xtream "get.php" link, or null. */
function xt_parts(string $url): ?array {
  if (!preg_match('#^(https?://[^/?\#]+)(?:/[^?\#]*)?/get\.php\?(.*)$#i', $url, $m)) return null;
  parse_str($m[2], $qs);
  if (empty($qs['username']) || !isset($qs['password'])) return null;
  return [$m[1], (string)$qs['username'], (string)$qs['password']];
}

/** Some providers switch off the M3U download (get.php) but keep the Xtream API that other apps use:
 *  the live channels and the movies are read from player_api.php and written as an M3U.
 *  $get(url) returns the body or ''. Series need one call per show, so they are left out here. */
/* ---------- safe downloads for links customers typed themselves (customer codes) ----------
   The host must be on the public internet (no local, private or reserved address), the connection is pinned to
   the address that was checked, and every redirect is checked again. Admin links keep the plain path. */
function host_public_ip(string $host): string {
  $host = trim($host, '[]');
  $ips = filter_var($host, FILTER_VALIDATE_IP) ? [$host] : [];
  if (!$ips) {
    foreach ((array)@dns_get_record($host, DNS_A | DNS_AAAA) as $r) { if (!empty($r['ip'])) $ips[] = $r['ip']; if (!empty($r['ipv6'])) $ips[] = $r['ipv6']; }
    if (!$ips) { $g = gethostbyname($host); if ($g !== $host) $ips[] = $g; }
  }
  if (!$ips) return '';
  foreach ($ips as $a) if (!filter_var($a, FILTER_VALIDATE_IP, FILTER_FLAG_NO_PRIV_RANGE | FILTER_FLAG_NO_RES_RANGE)) return '';
  return $ips[0];
}
/** Pins a cURL handle to the checked public address of $url; false when the host is not public. No redirects. */
function guard_curl($ch, string $url): bool {
  $u = parse_url($url);
  if (!$u || empty($u['host']) || !in_array(strtolower($u['scheme'] ?? ''), ['http', 'https'], true)) return false;
  $ip = host_public_ip($u['host']); if ($ip === '') return false;
  $port = (int)($u['port'] ?? (strtolower($u['scheme']) === 'https' ? 443 : 80));
  curl_setopt_array($ch, [CURLOPT_RESOLVE => [trim($u['host'], '[]') . ':' . $port . ':' . (strpos($ip, ':') !== false ? '[' . $ip . ']' : $ip)], CURLOPT_FOLLOWLOCATION => false]);
  return true;
}
/** GET $url (into $fh when given, else returned), following up to 5 redirects; with $guard each hop is checked.
    Returns [ok, status, body]. */
function fetch_url(string $url, array $opts, $fh = null, bool $guard = false): array {
  for ($hop = 0; $hop < 6; $hop++) {
    $ch = curl_init($url); $loc = '';
    curl_setopt_array($ch, $opts + [CURLOPT_USERAGENT => IPTV_UA, CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS, CURLOPT_ENCODING => '']);
    curl_setopt_array($ch, [CURLOPT_FOLLOWLOCATION => !$guard, CURLOPT_MAXREDIRS => 5,
      CURLOPT_HEADERFUNCTION => function ($c, $h) use (&$loc) { if (stripos($h, 'Location:') === 0) $loc = trim(substr($h, 9)); return strlen($h); }]);
    if ($fh) { ftruncate($fh, 0); rewind($fh); curl_setopt($ch, CURLOPT_FILE, $fh); } else curl_setopt($ch, CURLOPT_RETURNTRANSFER, true);
    if ($guard && !guard_curl($ch, $url)) { curl_close($ch); return [false, 0, '']; }
    $r = curl_exec($ch); $st = (int)curl_getinfo($ch, CURLINFO_RESPONSE_CODE); curl_close($ch);
    if ($guard && $st >= 300 && $st < 400 && $loc !== '') {
      if (!preg_match('#^https?://#i', $loc)) { $p = parse_url($url); $loc = $p['scheme'] . '://' . $p['host'] . (isset($p['port']) ? ':' . $p['port'] : '') . ($loc[0] === '/' ? $loc : '/' . $loc); }
      $url = $loc; continue;
    }
    return [$r !== false && $st > 0 && $st < 400, $st, $fh ? '' : (string)$r];
  }
  return [false, 0, ''];
}
function is_customer_code(?array $code): bool { return ($code['origin'] ?? '') === 'customer'; }

function xt_api_m3u(string $base, string $user, string $pass, callable $get): string {
  $api = function (string $action) use ($base, $user, $pass, $get) {
    $j = json_decode($get($base . '/player_api.php?' . http_build_query(['username' => $user, 'password' => $pass, 'action' => $action])), true);
    return is_array($j) ? $j : [];
  };
  $live = $api('get_live_streams');
  $vod = $api('get_vod_streams');
  if (!$live && !$vod) return '';
  $cats = function (array $l) { $m = []; foreach ($l as $c) if (is_array($c)) $m[(string)($c['category_id'] ?? '')] = (string)($c['category_name'] ?? ''); return $m; };
  $lc = $cats($api('get_live_categories'));
  $vc = $vod ? $cats($api('get_vod_categories')) : [];
  $clean = function ($s) { return str_replace(['"', "\r", "\n", ','], ["'", ' ', ' ', ' '], trim((string)$s)); };
  $u = rawurlencode($user); $p = rawurlencode($pass);
  $out = "#EXTM3U\n";
  foreach ($live as $x) {
    if (!is_array($x) || !isset($x['stream_id'])) continue;
    $out .= '#EXTINF:-1 tvg-id="' . $clean($x['epg_channel_id'] ?? '') . '" tvg-logo="' . $clean($x['stream_icon'] ?? '') . '" group-title="' . $clean($lc[(string)($x['category_id'] ?? '')] ?? '') . '",' . $clean($x['name'] ?? '') . "\n"
      . $base . '/live/' . $u . '/' . $p . '/' . (int)$x['stream_id'] . ".ts\n";
  }
  foreach ($vod as $x) {
    if (!is_array($x) || !isset($x['stream_id'])) continue;
    $ext = preg_replace('/[^a-z0-9]/i', '', (string)($x['container_extension'] ?? '')) ?: 'mp4';
    $out .= '#EXTINF:-1 tvg-logo="' . $clean($x['stream_icon'] ?? '') . '" group-title="' . $clean($vc[(string)($x['category_id'] ?? '')] ?? '') . '",' . $clean($x['name'] ?? '') . "\n"
      . $base . '/movie/' . $u . '/' . $p . '/' . (int)$x['stream_id'] . '.' . $ext . "\n";
  }
  return $out;
}

/** Checks a device (and its code) may watch right now. Returns [ok, error, device, code]. */
function access_state(array $device): array {
  $code = $device['code_id'] ? q('SELECT * FROM codes WHERE id=?', [$device['code_id']])->fetch() : null;
  $now = time();
  if ($device['status'] === 'blocked') return [false, 'device_blocked', $device, $code];
  if ($device['status'] === 'expired' || ($device['expires_at'] && $device['expires_at'] < $now)) return [false, !$code && ($device['created_by'] ?? '') === 'trial' ? 'trial_ended' : 'device_expired', $device, $code];
  if ($code) {
    if ($code['status'] === 'blocked') return [false, 'code_blocked', $device, $code];
    if (($code['origin'] ?? '') === 'customer') { $e = customer_code_error($code); if ($e) return [false, $e, $device, $code]; }
    if ($code['expires_at'] && $code['expires_at'] < $now) return [false, 'code_expired', $device, $code];
  }
  if (!$code && empty($device['custom_url']) && cfg()['default_url'] === '') return [false, 'no_playlist', $device, $code];
  if ((cfg()['vpn_all'] === '1' || ($code['block_vpn'] ?? 0) || $device['block_vpn']) && is_vpn(client_ip())) return [false, 'vpn_blocked', $device, $code];
  return [true, '', $device, $code];
}

/* Codes customers made themselves on /my: they work only while the panel's "Customer codes" switch is on,
   and, if the panel asks for a paid activation, once the admin has activated them. */
function customer_code_error(array $c): string {
  if (cfg()['cust_on'] !== '1') return 'code_paused';
  if ($c['status'] === 'pending') return 'code_pending';
  return '';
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
    'about' => $c['about_text'], 'contact' => $c['contact_text'],
    // the occasion theme (Ramadan, match day) and the dates it shows between
    'season' => in_array($c['season_theme'], ['ramadan', 'newyear'], true) ? ['theme' => $c['season_theme'], 'from' => $c['season_from'] !== '' ? (int)strtotime($c['season_from'] . ' 00:00:00') : 0, 'to' => $c['season_to'] !== '' ? (int)strtotime($c['season_to'] . ' 00:00:00') : 0] : null,
    'show_demo' => $c['show_demo'] === '1', 'show_own' => $c['show_own'] === '1', 'show_xtream' => $c['show_xtream'] === '1', 'cust' => $c['cust_on'] === '1' && $c['cust_login'] === '1', 'cust_url' => $c['cust_url'], 'show_code' => $c['show_code'] !== '0', 'relay' => $c['stream_relay'] === '1',
    // who sees your local content: the free demo, activated customers (code / trial / device). Never someone's own link.
    'allow_device_activation' => $c['allow_device_activation'] === '1',
    'renew' => $c['renew_on'] === '1' && $c['renew_link'] !== '' ? ['days' => (int)$c['renew_days'], 'link' => $c['renew_link']] : null,
    'tmdb' => $c['tmdb_key'] !== '',
    'ads' => $showAds && $nets ? [
      'networks' => $nets, 'house' => array_values(array_map(function ($h) { $h['img0'] = (string)$h['img']; $h['img'] = img_proxy($h['img0'], true); return $h; }, array_filter($a['house'], function ($h) { return !empty($h['img']) && empty($h['off']); }))),
      'banner' => (int)$a['banner'], 'interstitial' => (int)$a['interstitial'], 'placements' => $a['placements'],
      'first_delay' => (int)$a['first_delay'], 'interval' => (int)$a['interval'], 'max_count' => (int)$a['max_count'], 'period' => (int)$a['period'],
      'duration' => (int)$a['duration'], 'skip_after' => (int)$a['skip_after'], 'hours_from' => $a['hours_from'], 'hours_to' => $a['hours_to'],
    ] : null,
    'trial' => ['on' => !empty($c['trial']['enabled']) && (($c['trial']['mode'] ?? 'api') === 'pool' ? count((array)$c['trial']['pool']) > 0 : $c['trial']['api_key'] !== ''),
                'phone' => !empty($c['trial']['phone']), 'hours' => (int)$c['trial']['hours'],
                // lines are set up, so "Try demo" can hand out a trial line even when the trial button is off
                'ready' => (($c['trial']['mode'] ?? 'api') === 'pool' ? count((array)$c['trial']['pool']) > 0 : $c['trial']['api_key'] !== '')],
    'slider' => [
      'enabled' => !empty($c['slider']['enabled']), 'source' => (string)$c['slider']['source'], 'interval' => (int)$c['slider']['interval'], 'auto_count' => (int)$c['slider']['auto_count'],
      'slides' => array_values(array_map(function ($x) { $x['img'] = img_proxy((string)$x['img']); return $x; }, array_filter((array)$c['slider']['slides'], function ($x) { return !empty($x['img']) && empty($x['off']); }))),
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

/**
 * Gets one free-trial line: from the IPTV panel's reseller API, or the next ready line in the pool.
 * Returns [m3u url or null, panel line id, error code, panel message].
 */
function trial_line(array $t, string $note, bool $test = false): array {
  if (($t['mode'] ?? 'api') === 'pool') {
    if ($test) return [null, null, 'trial_pool_test', ''];
    $pool = array_values((array)$t['pool']);
    if (!$pool) return [null, null, 'trial_empty', ''];
    $u = array_shift($pool);
    $t['pool'] = $pool;
    setting_set('trial', json_encode($t, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES));
    return [$u, null, '', ''];
  }
  [$j, $raw, $cerr] = panel_call($t, ['action' => 'new', 'type' => 'm3u', 'sub' => (string)$t['sub'], 'pack' => (string)$t['pack'], 'country' => (string)$t['country'], 'notes' => $note]);
  if ($cerr !== '') return [null, null, 'trial_api', $cerr];
  if (is_array($j) && isset($j[0]) && is_array($j[0])) $j = $j[0];
  $st = $j['status'] ?? null;
  $url = (string)($j['url'] ?? '');
  if (is_array($j) && ($st === true || $st === 'true' || $st === 1 || $st === '1') && preg_match('#^https?://\S+$#i', $url)) {
    return [$url, isset($j['user_id']) ? (string)$j['user_id'] : null, '', (string)($j['message'] ?? '')];
  }
  $msg = is_array($j) ? (string)($j['message'] ?? $j['error'] ?? json_encode($j)) : strip_tags($raw);
  return [null, null, 'trial_api', mb_substr(trim($msg), 0, 300)];
}

/** Calls the IPTV panel's reseller API (GET, api_key added). Returns [decoded json or null, raw text, error]. */
function panel_call(array $t, array $params): array {
  if (($t['api_key'] ?? '') === '' || !preg_match('#^https://#i', (string)($t['api_url'] ?? ''))) return [null, '', 'API not set'];
  $q = array_filter($params + ['api_key' => (string)$t['api_key']], function ($v) { return $v !== '' && $v !== null; });
  $ch = curl_init($t['api_url'] . (strpos($t['api_url'], '?') === false ? '?' : '&') . http_build_query($q));
  curl_setopt_array($ch, [CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 25, CURLOPT_CONNECTTIMEOUT => 8, CURLOPT_FOLLOWLOCATION => true, CURLOPT_USERAGENT => 'VioraPlayer/1.0']);
  $raw = (string)curl_exec($ch);
  $cerr = curl_error($ch);
  curl_close($ch);
  if ($raw === '') return [null, '', $cerr ?: 'empty reply'];
  return [json_decode($raw, true), $raw, ''];
}

/** The reseller's credit balance from the panel (action=reseller), or null when it cannot be read. */
function panel_balance(array $t): ?float {
  [$j] = panel_call($t, ['action' => 'reseller']);
  return is_array($j) ? find_balance($j) : null;
}
function find_balance(array $j): ?float {
  foreach ($j as $k => $v) {
    if (is_string($k) && preg_match('/^(credits?|balance)$/i', $k) && is_numeric($v)) return (float)$v;
  }
  foreach ($j as $v) if (is_array($v) && ($b = find_balance($v)) !== null) return $b;
  return null;
}

/** Signature for img.php links, so it cannot be used to fetch arbitrary addresses. */
/* small pictures for the app (thumb.php): a key per activated device and day, given with the account check */
function thumb_key(string $dev, int $day = -1): string { if ($day < 0) $day = intdiv(time(), 86400); return substr(hash_hmac('sha256', 'thumb|' . strtoupper($dev) . '|' . $day, SETUP_KEY), 0, 20); }
function thumb_key_ok(string $dev, string $k): bool { $d = intdiv(time(), 86400); return $k !== '' && (hash_equals(thumb_key($dev, $d), $k) || hash_equals(thumb_key($dev, $d - 1), $k)); }
/** a picture from a public host: [mime, bytes] or null. Redirects are checked again; only raster images. */
function fetch_image(string $u): ?array {
  $body = ''; $big = false; $code = 0; $at = $u;
  for ($hop = 0; $hop < 4; $hop++) {
    $p = parse_url($at);
    $scheme = strtolower((string)($p['scheme'] ?? ''));
    if (!in_array($scheme, ['http', 'https'], true)) return null;
    $host = strtolower((string)($p['host'] ?? ''));
    if ($host === '') return null;
    $port = (int)($p['port'] ?? ($scheme === 'https' ? 443 : 80));
    $ip = filter_var($host, FILTER_VALIDATE_IP) ? $host : gethostbyname($host);
    if (!filter_var($ip, FILTER_VALIDATE_IP, FILTER_FLAG_NO_PRIV_RANGE | FILTER_FLAG_NO_RES_RANGE)) return null;
    $body = ''; $big = false; $loc = '';
    $ch = curl_init($at);
    curl_setopt_array($ch, [
      CURLOPT_RESOLVE => ["$host:$port:$ip"], CURLOPT_FOLLOWLOCATION => false, CURLOPT_TIMEOUT => 8, CURLOPT_CONNECTTIMEOUT => 4,
      CURLOPT_USERAGENT => 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36',
      CURLOPT_REFERER => $scheme . '://' . $host . '/',
      CURLOPT_HTTPHEADER => ['Accept: image/webp,image/apng,image/*,*/*;q=0.8'],
      CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS,
      CURLOPT_HEADERFUNCTION => function ($ch, $h) use (&$loc) { if (stripos($h, 'Location:') === 0) $loc = trim(substr($h, 9)); return strlen($h); },
      CURLOPT_WRITEFUNCTION => function ($ch, $c) use (&$body, &$big) { $body .= $c; if (strlen($body) > 4194304) { $big = true; return 0; } return strlen($c); },
    ]);
    curl_exec($ch);
    $code = curl_getinfo($ch, CURLINFO_RESPONSE_CODE);
    curl_close($ch);
    if ($code >= 300 && $code < 400 && $loc !== '') {
      if (!preg_match('#^https?://#i', $loc)) $loc = $scheme . '://' . $host . ($port !== ($scheme === 'https' ? 443 : 80) ? ':' . $port : '') . ($loc[0] === '/' ? $loc : '/' . $loc);
      $at = $loc; continue;
    }
    break;
  }
  $info = $big || $code !== 200 ? false : @getimagesizefromstring($body);
  if (!$info || !preg_match('#^image/(png|jpeg|gif|webp|bmp|x-ms-bmp)$#', (string)$info['mime'])) return null;
  return [(string)$info['mime'], $body, (int)$info[0], (int)$info[1]];
}
function img_sig(string $u): string { return substr(hash_hmac('sha256', $u, 'img|' . SETUP_KEY), 0, 24); }
function request_https(): bool {
  return (!empty($_SERVER['HTTPS']) && $_SERVER['HTTPS'] !== 'off') || strtolower($_SERVER['HTTP_X_FORWARDED_PROTO'] ?? '') === 'https' || (int)($_SERVER['SERVER_PORT'] ?? 0) === 443;
}
/** On a secure (https) site, http pictures are blocked by browsers: route them through img.php. */
function img_proxy(string $u, bool $always = false): string {
  // $always: also https pictures (your own ads), so a site that refuses hotlinking cannot break them
  if (!preg_match('#^https?://#i', $u) || (!$always && (!request_https() || !preg_match('#^http://#i', $u)))) return $u;
  if (empty($_SERVER['HTTP_HOST'])) return $u;
  if ($always && preg_match('#\.svg(\?|$)#i', $u)) return img_proxy($u, false); // drawings (svg) aren't relayed: kept as before
  $base = (request_https() ? 'https://' : 'http://') . ($_SERVER['HTTP_HOST'] ?? '') . rtrim(str_replace('\\', '/', dirname($_SERVER['SCRIPT_NAME'] ?? '/api/x.php')), '/') . '/img.php';
  return $base . '?u=' . rawurlencode($u) . '&s=' . img_sig($u);
}
/* ---------- Android push (Firebase Cloud Messaging, HTTP v1) ----------
   The service-account key (Firebase → Project settings → Service accounts) stays on this server. */
function fcm_ready(): bool { $sa = json_decode((string)cfg()['fcm_sa'], true); return is_array($sa) && !empty($sa['private_key']) && !empty($sa['client_email']) && !empty($sa['project_id']); }
function fcm_access_token(array $sa): ?string {
  $dir = dirname(DB_PATH); $cache = $dir . '/fcm.token';
  $c = @json_decode((string)@file_get_contents($cache), true);
  if (is_array($c) && ($c['exp'] ?? 0) > time() + 60 && ($c['who'] ?? '') === $sa['client_email']) return $c['token'];
  $b64 = function ($s) { return rtrim(strtr(base64_encode($s), '+/', '-_'), '='); };
  $now = time();
  $head = $b64(json_encode(['alg' => 'RS256', 'typ' => 'JWT']));
  $claim = $b64(json_encode(['iss' => $sa['client_email'], 'scope' => 'https://www.googleapis.com/auth/firebase.messaging', 'aud' => 'https://oauth2.googleapis.com/token', 'iat' => $now, 'exp' => $now + 3600]));
  $sig = '';
  if (!openssl_sign("$head.$claim", $sig, $sa['private_key'], 'sha256WithRSAEncryption')) return null;
  $ch = curl_init('https://oauth2.googleapis.com/token');
  curl_setopt_array($ch, [CURLOPT_RETURNTRANSFER => true, CURLOPT_POST => true, CURLOPT_TIMEOUT => 10,
    CURLOPT_POSTFIELDS => http_build_query(['grant_type' => 'urn:ietf:params:oauth:grant-type:jwt-bearer', 'assertion' => "$head.$claim." . $b64($sig)])]);
  $r = json_decode((string)curl_exec($ch), true); curl_close($ch);
  if (empty($r['access_token'])) return null;
  @file_put_contents($cache, json_encode(['token' => $r['access_token'], 'exp' => $now + (int)($r['expires_in'] ?? 3600), 'who' => $sa['client_email']]));
  @chmod($cache, 0600);
  return $r['access_token'];
}
/** Sends one push. $to: ['topic' => 'all'] or ['token' => '…']. Returns true when Firebase accepted it. */
function fcm_send(array $to, string $title, string $body, string $image = '', string $link = ''): bool {
  $sa = json_decode((string)cfg()['fcm_sa'], true);
  if (!is_array($sa) || empty($sa['project_id'])) return false;
  $tok = fcm_access_token($sa);
  if (!$tok) return false;
  $n = ['title' => $title, 'body' => $body !== '' ? $body : $title];
  if ($image) $n['image'] = $image;
  $msg = $to + ['notification' => $n, 'android' => ['priority' => 'high', 'notification' => ['channel_id' => 'news', 'sound' => 'default']], 'data' => ['link' => $link]];
  $ch = curl_init('https://fcm.googleapis.com/v1/projects/' . rawurlencode($sa['project_id']) . '/messages:send');
  curl_setopt_array($ch, [CURLOPT_RETURNTRANSFER => true, CURLOPT_POST => true, CURLOPT_TIMEOUT => 10, CURLOPT_POSTFIELDS => json_encode(['message' => $msg]),
    CURLOPT_HTTPHEADER => ['Content-Type: application/json', 'Authorization: Bearer ' . $tok]]);
  curl_exec($ch); $code = curl_getinfo($ch, CURLINFO_RESPONSE_CODE); curl_close($ch);
  if ($code === 404 && isset($to['token'])) q('UPDATE devices SET fcm_token=NULL WHERE fcm_token=?', [$to['token']]); // app removed
  return $code >= 200 && $code < 300;
}

/** Rewrites the tvg-logo="http://…" pictures of an M3U text. */
function m3u_fix_logos(string $text): string {
  if (!request_https()) return $text;
  return preg_replace_callback('/tvg-logo="(http:\/\/[^"]{1,900})"/i', function ($m) { return 'tvg-logo="' . htmlspecialchars(img_proxy(html_entity_decode($m[1])), ENT_QUOTES) . '"'; }, $text);
}

/* ---------- the Android app file (uploaded in the panel, served by app.php) ---------- */
function apk_path(): string { return dirname(DB_PATH) . '/app/app.apk'; }

/* ---------- backups: a copy of the database once a day (kept 20), and before a restore ---------- */
function backup_dir(): string { $d = dirname(DB_PATH) . '/backups'; if (!is_dir($d)) @mkdir($d, 0770, true); return $d; }
function backup_list(): array {
  $out = [];
  foreach (glob(backup_dir() . '/viora-*.sqlite.gz') ?: [] as $f) $out[] = ['name' => basename($f), 'size' => filesize($f), 'at' => filemtime($f)];
  usort($out, function ($a, $b) { return strcmp($b['name'], $a['name']); });
  return $out;
}
function backup_now(string $why = 'auto'): ?string {
  $dir = backup_dir();
  $tmp = $dir . '/viora-' . date('Ymd-His') . '-' . $why . '.sqlite';
  @unlink($tmp);
  try { db()->exec('VACUUM INTO ' . db()->quote($tmp)); } catch (Throwable $e) { if (!@copy(DB_PATH, $tmp)) return null; }
  // caches and counters are not worth keeping
  try { $p = new PDO('sqlite:' . $tmp); $p->exec('DELETE FROM tmdb_cache; DELETE FROM hits; DELETE FROM vpn_cache; VACUUM;'); $p = null; } catch (Throwable $e) {}
  $gz = $tmp . '.gz';
  $in = fopen($tmp, 'rb'); $out = gzopen($gz, 'wb6');
  if (!$in || !$out) { @unlink($tmp); return null; }
  while (!feof($in)) gzwrite($out, (string)fread($in, 1 << 16));
  fclose($in); gzclose($out); @unlink($tmp);
  foreach (array_slice(backup_list(), 20) as $old) @unlink($dir . '/' . $old['name']);
  return basename($gz);
}
/** Called on app check-ins: makes the daily copy when the last one is older than a day. */
function backup_maybe(): void {
  if (time() - (int)setting('backup_at', '0') < 86400) return;
  setting_set('backup_at', (string)time());
  backup_now('auto');
}
