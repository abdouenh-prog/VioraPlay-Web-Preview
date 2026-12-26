<?php
// Plays IPTV streams in the browser. The site is https and most IPTV servers are plain http and send
// no CORS headers, so a browser refuses to play them; this file passes the stream through the site.
//
//   POST {token, device_id, url}  → {"ok":true,"u":"…/api/stream.php?u=…&e=…&s=…"}  (a signed address)
//   GET  ?u=…&e=…&s=…              → the stream itself. HLS lists are rewritten so their parts come
//                                     through here as well.
//
// Only signed addresses are served (no open proxy), private and local hosts are refused at every
// redirect (the address is pinned), and the panel can switch it off ("Play in the browser through the site").
// The Android app never uses it: it plays the provider's address directly.
require __DIR__ . '/lib.php';

function st_cors(): void {
  header('Access-Control-Allow-Origin: *');
  header('Access-Control-Allow-Headers: Range, Content-Type');
  header('Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges');
  header('Access-Control-Allow-Methods: GET, POST, OPTIONS');
}
function st_sig(string $u, int $e): string { return substr(hash_hmac('sha256', $u . '|' . $e, 'stream|' . SETUP_KEY), 0, 32); }
function st_b64(string $s): string { return rtrim(strtr(base64_encode($s), '+/', '-_'), '='); }
function st_unb64(string $s): string { return (string)base64_decode(strtr($s, '-_', '+/')); }
function st_self(): string {
  $https = request_https();
  $host = $_SERVER['HTTP_HOST'] ?? 'localhost';
  $path = strtok($_SERVER['REQUEST_URI'] ?? '/api/stream.php', '?');
  return ($https ? 'https' : 'http') . '://' . $host . $path;
}
function st_link(string $u, int $e): string { return st_self() . '?u=' . st_b64($u) . '&e=' . $e . '&s=' . st_sig($u, $e); }

/** The public address the host resolves to, or '' for a private, local or unknown one. */
function st_addr(string $host): string {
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
function st_url_ok(string $url): bool {
  $u = parse_url($url);
  return $u && in_array(strtolower($u['scheme'] ?? ''), ['http', 'https'], true) && !empty($u['host']) && !isset($u['user']) && strlen($url) <= 2000;
}

st_cors();
if ($_SERVER['REQUEST_METHOD'] === 'OPTIONS') { http_response_code(204); exit; }
if (cfg()['stream_relay'] !== '1') { http_response_code(403); exit('off'); }
$ip = client_ip();
if (ip_blocked($ip)) { http_response_code(403); exit; }

// ---- sign an address for this viewer ----
if ($_SERVER['REQUEST_METHOD'] === 'POST') {
  $b = body();
  $id = strtoupper(trim((string)($b['device_id'] ?? '')));
  if (!valid_device_id($id)) fail('bad_device');
  $dev = device_by_token((string)($b['token'] ?? ''), $id);
  // activated devices, or (when the panel allows it) people who play their own M3U link
  if (!$dev && cfg()['show_own'] !== '1' && cfg()['show_demo'] !== '1') fail('auth', 401);
  if ($dev && !access_state($dev)[0]) fail('expired', 403);
  if (!rate_ok('stsign:' . $ip, 600, 3600)) fail('rate_limited', 429);
  $url = trim((string)($b['url'] ?? ''));
  if (!st_url_ok($url)) fail('bad_url');
  $e = time() + 12 * 3600;
  json_out(['ok' => true, 'u' => st_link($url, $e)]);
}

// ---- pass a signed address through ----
$url = st_unb64((string)($_GET['u'] ?? ''));
$e = (int)($_GET['e'] ?? 0);
if ($url === '' || $e < time() || !hash_equals(st_sig($url, $e), (string)($_GET['s'] ?? '')) || !st_url_ok($url)) { http_response_code(403); exit('bad link'); }
if (!rate_ok('stget:' . $ip, 20000, 3600)) { http_response_code(429); exit; }

@set_time_limit(0);
@ini_set('zlib.output_compression', '0');
while (ob_get_level()) ob_end_clean();
ignore_user_abort(false);

$range = isset($_SERVER['HTTP_RANGE']) && preg_match('/^bytes=\d*-\d*$/', $_SERVER['HTTP_RANGE']) ? $_SERVER['HTTP_RANGE'] : '';

for ($hop = 0; $hop < 6; $hop++) {
  $u = parse_url($url);
  if (!st_url_ok($url)) break;
  $port = (int)($u['port'] ?? (strtolower($u['scheme']) === 'https' ? 443 : 80));
  $addr = st_addr($u['host']);
  if ($addr === '') { http_response_code(403); exit('host'); }
  $isList = (bool)preg_match('/\.m3u8?$/i', $u['path'] ?? '');
  $status = 0; $hdr = []; $sent = false; $list = ''; $big = false;
  $ch = curl_init($url);
  curl_setopt_array($ch, [
    CURLOPT_FOLLOWLOCATION => false, CURLOPT_CONNECTTIMEOUT => 10, CURLOPT_TIMEOUT => 0, CURLOPT_LOW_SPEED_LIMIT => 1, CURLOPT_LOW_SPEED_TIME => 30,
    CURLOPT_USERAGENT => IPTV_UA, CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS,
    CURLOPT_RESOLVE => [trim($u['host'], '[]') . ':' . $port . ':' . (strpos($addr, ':') !== false ? '[' . $addr . ']' : $addr)],
    CURLOPT_HTTPHEADER => $range ? ['Range: ' . $range] : [],
    CURLOPT_BUFFERSIZE => 65536,
    CURLOPT_HEADERFUNCTION => function ($c, $line) use (&$status, &$hdr) {
      if (preg_match('#^HTTP/\S+\s+(\d+)#', $line, $m)) { $status = (int)$m[1]; $hdr = []; }
      elseif (strpos($line, ':') !== false) { [$k, $v] = explode(':', $line, 2); $hdr[strtolower(trim($k))] = trim($v); }
      return strlen($line);
    },
    CURLOPT_WRITEFUNCTION => function ($c, $chunk) use (&$status, &$hdr, &$sent, &$list, &$big, &$isList) {
      if ($status >= 300 && $status < 400) return strlen($chunk); // a redirect: followed below
      if (!$sent && !$isList && $list === '' && (stripos($hdr['content-type'] ?? '', 'mpegurl') !== false || strncmp(ltrim($chunk), '#EXTM3U', 7) === 0)) $isList = true;
      if ($isList) { $list .= $chunk; if (strlen($list) > 4 * 1048576) { $big = true; return 0; } return strlen($chunk); }
      if (!$sent) {
        http_response_code($status ?: 200);
        header('Content-Type: ' . ($hdr['content-type'] ?? 'application/octet-stream'));
        foreach (['content-length', 'content-range', 'accept-ranges'] as $k) if (isset($hdr[$k])) header(ucwords($k, '-') . ': ' . $hdr[$k]);
        header('Cache-Control: no-store');
        header('X-Accel-Buffering: no');
        $sent = true;
      }
      echo $chunk; @flush();
      return connection_aborted() ? 0 : strlen($chunk);
    },
  ]);
  curl_exec($ch);
  $next = (string)curl_getinfo($ch, CURLINFO_REDIRECT_URL);
  $final = (string)curl_getinfo($ch, CURLINFO_EFFECTIVE_URL) ?: $url;
  curl_close($ch);
  if ($status >= 300 && $status < 400 && $next !== '') { $url = $next; continue; }
  if ($sent) exit;
  if ($status < 200 || $status >= 300 || $big) { http_response_code($status >= 400 ? $status : 502); exit; }
  // an HLS list: every address in it (parts, other qualities, keys) comes through here too, signed
  $e2 = time() + 12 * 3600;
  $abs = function (string $ref) use ($final) {
    if (preg_match('#^https?://#i', $ref)) return $ref;
    $b = parse_url($final);
    $root = $b['scheme'] . '://' . $b['host'] . (isset($b['port']) ? ':' . $b['port'] : '');
    if (strncmp($ref, '//', 2) === 0) return $b['scheme'] . ':' . $ref;
    if ($ref !== '' && $ref[0] === '/') return $root . $ref;
    $dir = preg_replace('#/[^/]*$#', '/', $b['path'] ?? '/');
    return $root . $dir . $ref;
  };
  $out = [];
  foreach (preg_split('/\r?\n/', $list) as $line) {
    $t = trim($line);
    if ($t === '') { $out[] = ''; continue; }
    if ($t[0] === '#') {
      $out[] = preg_replace_callback('/URI="([^"]+)"/', function ($m) use ($abs, $e2) { return 'URI="' . st_link($abs($m[1]), $e2) . '"'; }, $t);
      continue;
    }
    $out[] = st_link($abs($t), $e2);
  }
  header('Content-Type: application/vnd.apple.mpegurl');
  header('Cache-Control: no-store');
  echo implode("\n", $out);
  exit;
}
http_response_code(502);
