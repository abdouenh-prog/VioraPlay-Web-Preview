<?php
// ===== VioraPlayer server settings — edit before uploading =====

// A secret you type once to create the first admin account.
// Setup stays locked while this is 'CHANGE-ME'.
const SETUP_KEY = 'CHANGE-ME';

// SQLite database file. Best placed outside the public web folder,
// e.g. '/home/youruser/viora-data/viora.sqlite'. By default it lives in
// api/data/ under a name derived from SETUP_KEY, so it cannot be guessed
// even on servers that ignore .htaccess. (Changing SETUP_KEY later
// starts a new, empty database.)
define('DB_PATH', __DIR__ . '/data/viora-' . substr(hash('sha256', SETUP_KEY . __DIR__), 0, 24) . '.sqlite');

// Which websites may call the activation API ('*' = any).
// Example: ['https://yourname.github.io']
const ALLOWED_ORIGINS = ['*'];

// VPN detection uses the free ip-api.com service (non-commercial use only).
// Set to false to switch VPN checks off entirely.
const VPN_CHECK = true;

// Activation attempts allowed per IP address every 15 minutes.
const ACTIVATE_LIMIT = 20;
