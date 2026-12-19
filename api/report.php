<?php
// POST {device_id, token?, kind, name, group, url, reason} → a customer says a channel or film does not work.
// One report per device and item a day; the panel shows them grouped, most reported first.
require __DIR__ . '/lib.php';
cors();
if ($_SERVER['REQUEST_METHOD'] !== 'POST') fail('method', 405);
$b = body();
$devId = strtoupper(trim((string)($b['device_id'] ?? '')));
if (!valid_device_id($devId)) fail('bad_device');
if (ip_blocked(client_ip())) fail('ip_blocked', 403);
if (!rate_ok('rep:' . client_ip(), 30, 3600)) fail('rate_limited', 429);
$kind = in_array($b['kind'] ?? '', ['live', 'movie', 'episode', 'series'], true) ? $b['kind'] : 'live';
$name = mb_substr(trim((string)($b['name'] ?? '')), 0, 160);
$grp = mb_substr(trim((string)($b['group'] ?? '')), 0, 120);
$url = mb_substr(trim((string)($b['url'] ?? '')), 0, 2000);
if ($name === '') fail('empty');
if ($url !== '' && !preg_match('#^[a-z][a-z0-9+.-]*://\S+$#i', $url)) $url = '';
$reason = in_array($b['reason'] ?? '', ['noplay', 'freeze', 'wrong'], true) ? $b['reason'] : 'noplay';
$now = time();
$k = sha1($kind . '|' . mb_strtolower($name) . '|' . mb_strtolower($grp));
$r = q('SELECT id FROM reports WHERE k=?', [$k])->fetch();
if ($r && q('SELECT 1 FROM report_by WHERE report_id=? AND device_id=? AND at>?', [$r['id'], $devId, $now - 86400])->fetchColumn()) json_out(['ok' => true, 'again' => true]);
if (!$r) { q('INSERT INTO reports(k,kind,name,grp,url,first_at,last_at) VALUES(?,?,?,?,?,?,?)', [$k, $kind, $name, $grp, $url, $now, $now]); $id = (int)db()->lastInsertId(); }
else $id = (int)$r['id'];
q("UPDATE reports SET cnt=cnt+1, r_$reason=r_$reason+1, last_at=?, status='open', url=CASE WHEN ?<>'' THEN ? ELSE url END WHERE id=?", [$now, $url, $url, $id]);
q('INSERT INTO report_by(report_id,device_id,at) VALUES(?,?,?)', [$id, $devId, $now]);
if (mt_rand(1, 50) === 1) q('DELETE FROM report_by WHERE at<?', [$now - 60 * 86400]);
json_out(['ok' => true]);
