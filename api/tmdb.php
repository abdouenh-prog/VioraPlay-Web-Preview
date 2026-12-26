<?php
// GET ?type=movie|tv&q=Title&y=2024&lang=ar|en → story, rating, genres, runtime, cast with photos, director
// and trailer from TMDB.  GET ?type=tv&id=123&season=1&lang=… → the episodes of one season.
// The TMDB key stays on the server (Settings → Integrations); answers are cached.
require __DIR__ . '/lib.php';
cors();
$key = (string)cfg()['tmdb_key'];
if ($key === '') fail('tmdb_off', 404);
$type = ($_GET['type'] ?? '') === 'tv' ? 'tv' : 'movie';
$lang = ['ar' => 'ar', 'fr' => 'fr-FR'][$_GET['lang'] ?? ''] ?? 'en-US';
$get = function (string $path, array $qs) use ($key) {
  $headers = ['Accept: application/json'];
  if (strlen($key) > 40) $headers[] = 'Authorization: Bearer ' . $key; else $qs['api_key'] = $key;
  $ch = curl_init("https://api.themoviedb.org/3/$path?" . http_build_query($qs));
  curl_setopt_array($ch, [CURLOPT_RETURNTRANSFER => true, CURLOPT_TIMEOUT => 8, CURLOPT_CONNECTTIMEOUT => 4, CURLOPT_HTTPHEADER => $headers]);
  $r = json_decode((string)curl_exec($ch), true);
  curl_close($ch);
  return is_array($r) ? $r : null;
};
$img = function ($p, $size) { return $p ? "https://image.tmdb.org/t/p/$size$p" : ''; };
$cached = function (string $ck, int $days) {
  $hit = q('SELECT v FROM tmdb_cache WHERE k=? AND at>?', [$ck, time() - $days * 86400])->fetchColumn();
  if ($hit !== false) { header('Cache-Control: public, max-age=86400'); echo $hit; exit; }
  if (!rate_ok('tmdb:' . client_ip(), 400, 3600)) fail('rate_limited', 429);
};
$save = function (string $ck, array $data) {
  $out = json_encode($data, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
  q('INSERT OR REPLACE INTO tmdb_cache(k,v,at) VALUES(?,?,?)', [$ck, $out, time()]);
  header('Cache-Control: public, max-age=86400');
  echo $out; exit;
};
header('Content-Type: application/json; charset=utf-8');

/* ---------- one season of a series ---------- */
if (isset($_GET['season'])) {
  $id = (int)($_GET['id'] ?? 0); $sn = max(0, min(100, (int)$_GET['season']));
  if (!$id) fail('empty');
  $ck = sha1("season|$id|$sn|$lang");
  $cached($ck, 7);
  $r = $get("tv/$id/season/$sn", ['language' => $lang]) ?: [];
  $en = null; $eps = [];
  foreach ((array)($r['episodes'] ?? []) as $k => $e) {
    $ov = trim((string)($e['overview'] ?? ''));
    if ($ov === '' && $lang !== 'en-US') { if ($en === null) $en = $get("tv/$id/season/$sn", ['language' => 'en-US']) ?: []; $ov = trim((string)($en['episodes'][$k]['overview'] ?? '')); }
    $eps[] = ['n' => (int)($e['episode_number'] ?? 0), 'name' => (string)($e['name'] ?? ''), 'overview' => mb_substr($ov, 0, 600),
              'still' => $img($e['still_path'] ?? '', 'w300'), 'runtime' => (int)($e['runtime'] ?? 0)];
  }
  $save($ck, ['ok' => true, 'episodes' => $eps]);
}

/* ---------- a movie or a series ---------- */
// "EN- Series Name S01 E02 (2019) [4K]" → "Series Name"
$q = (string)($_GET['q'] ?? '');
$q = preg_replace('/^\s*[A-Z]{2,3}\s*[-|:]\s*/u', '', $q);
$q = preg_replace('/\s*[-–|:]?\s*(S\d{1,2}\s*(E\d{1,4})?|Season\s*\d+|الموسم\s*\d+)\b.*$/iu', '', $q);
$title = mb_substr(trim(preg_replace('/\s*[\[(].*?[\])]\s*|\b(1080p|720p|4k|hd|fhd|uhd|multi|vostfr|subbed|dubbed)\b/iu', ' ', $q)), 0, 120);
$year = preg_match('/^(19|20)\d\d$/', (string)($_GET['y'] ?? '')) ? $_GET['y'] : '';
if (!$year && preg_match('/\((19|20)\d\d\)/', (string)($_GET['q'] ?? ''), $m)) $year = substr($m[0], 1, 4);
if ($title === '') fail('empty');
$ck = sha1("v3|$type|$title|$year|$lang");
$cached($ck, 30);

$qs = ['query' => $title, 'language' => $lang, 'include_adult' => 'false'];
if ($year) $qs[$type === 'tv' ? 'first_air_date_year' : 'year'] = $year;
$r = $get("search/$type", $qs);
if (!$r || !isset($r['results'])) fail('upstream', 502);
if (!$r['results'] && $year) { unset($qs['year'], $qs['first_air_date_year']); $r = $get("search/$type", $qs) ?: ['results' => []]; }
$x = $r['results'][0] ?? null;
if (!$x) $save($ck, ['ok' => true, 'found' => false]);

$d = $get("$type/{$x['id']}", ['language' => $lang, 'append_to_response' => 'credits,videos', 'include_video_language' => ($lang === 'ar' ? 'ar,en' : 'en')]) ?: [];
$overview = trim((string)($d['overview'] ?? $x['overview'] ?? ''));
if ($overview === '' && $lang !== 'en-US') { $e = $get("$type/{$x['id']}", ['language' => 'en-US']); $overview = trim((string)($e['overview'] ?? '')); }
$cast = [];
foreach (array_slice((array)($d['credits']['cast'] ?? []), 0, 15) as $c)
  $cast[] = ['name' => (string)($c['name'] ?? ''), 'role' => (string)($c['character'] ?? ''), 'photo' => $img($c['profile_path'] ?? '', 'w185')];
$dir = [];
if ($type === 'movie') { foreach ((array)($d['credits']['crew'] ?? []) as $c) if (($c['job'] ?? '') === 'Director') $dir[] = ['name' => (string)$c['name'], 'photo' => $img($c['profile_path'] ?? '', 'w185')]; }
else foreach ((array)($d['created_by'] ?? []) as $c) $dir[] = ['name' => (string)$c['name'], 'photo' => $img($c['profile_path'] ?? '', 'w185')];
$trailer = '';
foreach ((array)($d['videos']['results'] ?? []) as $v) if (($v['site'] ?? '') === 'YouTube' && in_array($v['type'] ?? '', ['Trailer', 'Teaser'], true)) { $trailer = (string)$v['key']; break; }
$runtime = (int)($d['runtime'] ?? ($d['episode_run_time'][0] ?? 0));
$save($ck, ['ok' => true, 'found' => true, 'id' => (int)$x['id'], 'title' => $d['title'] ?? $d['name'] ?? $x['title'] ?? $x['name'] ?? '', 'overview' => $overview,
  'rating' => round((float)($x['vote_average'] ?? 0), 1), 'year' => substr((string)($x['release_date'] ?? $x['first_air_date'] ?? ''), 0, 4),
  'genres' => array_values(array_map(function ($g) { return (string)$g['name']; }, (array)($d['genres'] ?? []))),
  'runtime' => $runtime, 'seasons' => (int)($d['number_of_seasons'] ?? 0), 'cast' => $cast, 'director' => array_slice($dir, 0, 3),
  'trailer' => preg_match('/^[\w-]{6,20}$/', $trailer) ? $trailer : '',
  'poster' => $img($x['poster_path'] ?? '', 'w342'), 'backdrop' => $img($x['backdrop_path'] ?? '', 'w780')]);
