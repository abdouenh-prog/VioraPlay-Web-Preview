<?php
// GET ?type=movie|tv&q=Title&y=2024 → poster, backdrop, overview and rating from TMDB.
// The TMDB key stays on the server (Settings → Integrations); answers are cached for 30 days.
require __DIR__ . '/lib.php';
cors();
$key = (string)cfg()['tmdb_key'];
if ($key === '') fail('tmdb_off', 404);
$type = ($_GET['type'] ?? '') === 'tv' ? 'tv' : 'movie';
$title = mb_substr(trim(preg_replace('/\s*[\[(].*?[\])]\s*|\b(1080p|720p|4k|hd|fhd|uhd|multi|vostfr)\b/i', ' ', (string)($_GET['q'] ?? ''))), 0, 120);
$year = preg_match('/^(19|20)\d\d$/', (string)($_GET['y'] ?? '')) ? $_GET['y'] : '';
$lang = ($_GET['lang'] ?? '') === 'ar' ? 'ar' : 'en-US';
if ($title === '') fail('empty');
$ck = sha1("$type|$title|$year|$lang");
$hit = q('SELECT v FROM tmdb_cache WHERE k=? AND at>?', [$ck, time() - 30 * 86400])->fetchColumn();
if ($hit !== false) { header('Cache-Control: public, max-age=86400'); echo $hit; exit; }
if (!rate_ok('tmdb:' . client_ip(), 300, 3600)) fail('rate_limited', 429);
$qs = ['query' => $title, 'language' => $lang, 'include_adult' => 'false'];
if ($year) $qs[$type === 'tv' ? 'first_air_date_year' : 'year'] = $year;
$headers = ['Accept: application/json'];
if (strlen($key) > 40) $headers[] = 'Authorization: Bearer ' . $key; else $qs['api_key'] = $key;
$ch = curl_init("https://api.themoviedb.org/3/search/$type?" . http_build_query($qs));
curl_setopt_array($ch, [CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 8, CURLOPT_CONNECTTIMEOUT => 4, CURLOPT_HTTPHEADER => $headers]);
$r = json_decode((string)curl_exec($ch), true);
curl_close($ch);
if (!is_array($r) || !isset($r['results'])) fail('upstream', 502);
$x = $r['results'][0] ?? null;
$img = function ($p, $size) { return $p ? "https://image.tmdb.org/t/p/$size$p" : ''; };
$out = json_encode($x ? ['ok' => true, 'found' => true, 'title' => $x['title'] ?? $x['name'] ?? '', 'overview' => $x['overview'] ?? '',
  'rating' => round((float)($x['vote_average'] ?? 0), 1), 'year' => substr((string)($x['release_date'] ?? $x['first_air_date'] ?? ''), 0, 4),
  'poster' => $img($x['poster_path'] ?? '', 'w342'), 'backdrop' => $img($x['backdrop_path'] ?? '', 'w780')] : ['ok' => true, 'found' => false],
  JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
q('INSERT OR REPLACE INTO tmdb_cache(k,v,at) VALUES(?,?,?)', [$ck, $out, time()]);
header('Content-Type: application/json; charset=utf-8');
echo $out;
