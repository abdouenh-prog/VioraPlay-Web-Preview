<?php
// POST {url, device_id} → the text of a playlist the customer typed in "Add your M3U link".
// Only when the panel turns that option on. Most IPTV servers do not let a web page read
// their list directly, so the server fetches it. Private and local addresses are refused,
// every redirect is checked again, and the size and the rate are capped.
require __DIR__ . '/lib.php';
cors();
if ($_SERVER['REQUEST_METHOD'] !== 'POST') fail('method', 405);
if (cfg()['show_own'] !== '1') fail('own_off', 403);
$b = body();
if (!valid_device_id(strtoupper(trim((string)($b['device_id'] ?? ''))))) fail('bad_device');
$ip = client_ip();
if (ip_blocked($ip)) fail('ip_blocked', 403);
if (!rate_ok('own:' . $ip, 20, 3600)) fail('rate_limited', 429);
@set_time_limit(180);

/** The public IPv4/IPv6 address the host resolves to, or '' for a private, local or unknown one. */
function public_addr(string $host): string {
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

/** GET with the address checked at every hop (no private or local hosts). Returns [status, body]; status 0 = refused. */
function guarded_get(string $url, int $max): array {
  for ($hop = 0; $hop < 5; $hop++) {
    $u = parse_url($url);
    if (!$u || !in_array(strtolower($u['scheme'] ?? ''), ['http', 'https'], true) || empty($u['host']) || isset($u['user'])) return [0, ''];
    $port = (int)($u['port'] ?? (strtolower($u['scheme']) === 'https' ? 443 : 80));
    $addr = public_addr($u['host']);
    if ($addr === '') return [0, ''];
    $data = ''; $big = false;
    $ch = curl_init($url);
    curl_setopt_array($ch, [
      CURLOPT_FOLLOWLOCATION => false, CURLOPT_CONNECTTIMEOUT => 10, CURLOPT_TIMEOUT => 150,
      CURLOPT_USERAGENT => IPTV_UA, CURLOPT_PROTOCOLS => CURLPROTO_HTTP | CURLPROTO_HTTPS, CURLOPT_ENCODING => '',
      CURLOPT_RESOLVE => [trim($u['host'], '[]') . ':' . $port . ':' . (strpos($addr, ':') !== false ? '[' . $addr . ']' : $addr)],
      CURLOPT_HEADER => false,
      CURLOPT_WRITEFUNCTION => function ($c, $chunk) use (&$data, &$big, $max) { $data .= $chunk; if (strlen($data) > $max) { $big = true; return 0; } return strlen($chunk); },
    ]);
    curl_exec($ch);
    $status = (int)curl_getinfo($ch, CURLINFO_RESPONSE_CODE);
    $next = (string)curl_getinfo($ch, CURLINFO_REDIRECT_URL);
    curl_close($ch);
    if ($big) fail('too_big', 413);
    if ($status >= 300 && $status < 400 && $next !== '') { $url = $next; continue; }
    return [$status, $data];
  }
  return [0, ''];
}
$isM3u = function (string $d) { $h = substr($d, 0, 2048); return stripos($h, '#EXTM3U') !== false || stripos($h, '#EXTINF') !== false; };

$url = trim((string)($b['url'] ?? ''));
$max = 80 * 1048576;
$u0 = parse_url($url);
if (!$u0 || !in_array(strtolower($u0['scheme'] ?? ''), ['http', 'https'], true) || empty($u0['host']) || isset($u0['user']) || public_addr($u0['host']) === '') fail('bad_url');
[$status, $data] = guarded_get($url, $max);
if ($status < 200 || $status >= 300 || strlen($data) < 8 || !$isM3u($data)) {
  // the M3U download refused: many providers still answer the Xtream API that other apps use
  $xp = xt_parts($url);
  $data = $xp ? xt_api_m3u($xp[0], $xp[1], $xp[2], function ($u) use ($max) { [$st, $d] = guarded_get($u, $max); return $st >= 200 && $st < 300 ? $d : ''; }) : '';
  if ($data === '') fail($status >= 200 && $status < 300 ? 'not_m3u' : 'upstream', $status >= 200 && $status < 300 ? 422 : 502);
}
while (ob_get_level()) ob_end_clean();
header('Content-Type: audio/x-mpegurl; charset=utf-8');
header('Cache-Control: no-store');
echo $data;
