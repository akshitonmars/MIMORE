import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildUpdateManifest,
  DEFAULT_WHATS_NEW_FALLBACK,
  extractExplicitUserNotes,
  fetchLatestAppVersion,
  humanizeReleaseNotes,
  isCleanHumanBullet,
  parseGitHubReleasePayload,
  resetVersionCacheForTests,
} from '../api/v1/_lib/updateManifest.js';

const env = {
  MIMORE_ANDROID_LATEST_VERSION_CODE: '12',
  MIMORE_ANDROID_MIN_SUPPORTED_VERSION_CODE: '10',
  MIMORE_ANDROID_LATEST_VERSION_NAME: '0.4.5',
  MIMORE_ANDROID_RELEASE_NOTES: 'Stability improvements',
  MIMORE_ANDROID_APK_URL: 'https://downloads.example.com/mimore-0.4.5.apk',
  MIMORE_ANDROID_APK_SHA256: 'a'.repeat(64),
  MIMORE_ANDROID_PLAY_STORE_URL: 'https://play.google.com/store/apps/details?id=com.mimore.app',
};

test('direct distribution receives a signed-release download URL when behind', () => {
  const result = buildUpdateManifest({ env, query: { versionCode: '11', distribution: 'direct' } });
  assert.equal(result.status, 200);
  assert.equal(result.body.update_available, true);
  assert.equal(result.body.force_update, false);
  assert.equal(result.body.download_url, env.MIMORE_ANDROID_APK_URL);
  assert.equal(result.body.download_sha256, 'a'.repeat(64));
  assert.equal(result.body.play_store_url, null);
});

test('Play distribution receives the Play listing rather than a sideload APK', () => {
  const result = buildUpdateManifest({ env, query: { versionCode: '11', distribution: 'play' } });
  assert.equal(result.status, 200);
  assert.equal(result.body.download_url, null);
  assert.equal(result.body.play_store_url, env.MIMORE_ANDROID_PLAY_STORE_URL);
});

test('current installations are told no update is available', () => {
  const result = buildUpdateManifest({ env, query: { versionCode: '12', distribution: 'direct' } });
  assert.equal(result.status, 200);
  assert.equal(result.body.update_available, false);
  assert.equal(result.body.download_url, null);
});

test('minimum supported version forces an update', () => {
  const result = buildUpdateManifest({ env, query: { versionCode: '9', distribution: 'direct' } });
  assert.equal(result.status, 200);
  assert.equal(result.body.force_update, true);
});

test('a global force-update switch applies only when a newer version exists', () => {
  const result = buildUpdateManifest({
    env: { ...env, MIMORE_ANDROID_FORCE_UPDATE: 'true' },
    query: { versionCode: '11', distribution: 'play' },
  });
  assert.equal(result.body.force_update, true);
});

test('missing release configuration fails closed', () => {
  const result = buildUpdateManifest({ env: {}, query: { versionCode: '11' } });
  assert.equal(result.status, 503);
});

test('direct update is not advertised until an HTTPS APK URL is configured', () => {
  const result = buildUpdateManifest({
    env: { ...env, MIMORE_ANDROID_APK_URL: 'http://insecure.example.com/app.apk' },
    query: { versionCode: '11', distribution: 'direct' },
  });
  assert.equal(result.status, 503);
});

test('invalid distribution and version inputs are rejected', () => {
  assert.equal(buildUpdateManifest({ env, query: { versionCode: '11', distribution: 'other' } }).status, 400);
  assert.equal(buildUpdateManifest({ env, query: { versionCode: '0' } }).status, 400);
});

test('direct update requires a valid SHA-256 checksum', () => {
  const result = buildUpdateManifest({
    env: { ...env, MIMORE_ANDROID_APK_SHA256: '' },
    query: { versionCode: '11', distribution: 'direct' },
  });
  assert.equal(result.status, 503);
  assert.match(result.body.error, /SHA-256/);
});

test('parseGitHubReleasePayload extracts version code, apk_url, release_notes, and optional flag', () => {
  const parsed = parseGitHubReleasePayload({
    tag_name: 'v0.10.7+74',
    body: [
      '## What\'s Changed',
      '- Faster Desk streaming',
      '- Improved sidebar spacing',
      'versionCode: 74',
      '**Full Changelog**: https://github.com/akshitonmars/Mimore/compare/v0.10.6...v0.10.7+74',
    ].join('\n'),
    assets: [
      { name: 'app-release.sha256', browser_download_url: 'https://github.com/akshitonmars/Mimore/releases/download/v0.10.7+74/app-release.sha256' },
      { name: 'Mimore-v0.10.7-release.apk', browser_download_url: 'https://github.com/akshitonmars/Mimore/releases/download/v0.10.7+74/Mimore-v0.10.7-release.apk' },
    ],
  });
  assert.equal(parsed.latest_version_code, 74);
  assert.equal(parsed.latest_version_name, '0.10.7');
  assert.equal(parsed.min_supported_version_code, 74);
  assert.equal(parsed.force_update, true);
  assert.ok(parsed.apk_url.endsWith('.apk'));
  assert.deepEqual(parsed.release_notes, ['Faster Desk streaming', 'Improved sidebar spacing']);

  const optional = parseGitHubReleasePayload({
    tag_name: 'v0.10.8+75',
    body: '[optional]\n- Minor tweak',
    assets: [{ name: 'Mimore.apk', browser_download_url: 'https://github.com/akshitonmars/Mimore/releases/download/v0.10.8+75/Mimore.apk' }],
  });
  assert.equal(optional.force_update, false);
  assert.equal(optional.min_supported_version_code, 0);

  const noApk = parseGitHubReleasePayload({
    tag_name: 'v0.10.9+76',
    body: '- Draft without APK',
    assets: [],
  });
  assert.equal(noApk.force_update, false);
  assert.equal(noApk.apk_url, '');

  const bodyFallback = parseGitHubReleasePayload({
    tag_name: 'v0.11.0',
    body: 'versionCode: 80\n- Major update',
    assets: [{ name: 'app.apk', browser_download_url: 'https://github.com/akshitonmars/Mimore/releases/download/v0.11.0/app.apk' }],
  });
  assert.equal(bodyFallback.latest_version_code, 80);
  assert.equal(bodyFallback.latest_version_name, '0.11.0');
  assert.equal(bodyFallback.force_update, true);
});

test('fetchLatestAppVersion caches 60s and fails open on GitHub errors', async () => {
  resetVersionCacheForTests();
  let calls = 0;
  let now = 1_700_000_000_000;
  const mockFetch = async (url, opts) => {
    calls += 1;
    assert.equal(opts.headers['User-Agent'], 'Mimore-Backend');
    return new Response(JSON.stringify({
      tag_name: 'v0.10.7+74',
      body: '- Bug fixes',
      assets: [{ name: 'Mimore.apk', browser_download_url: 'https://github.com/akshitonmars/Mimore/releases/download/v0.10.7+74/Mimore.apk' }],
    }), { status: 200 });
  };

  const first = await fetchLatestAppVersion({ env: {}, fetchImpl: mockFetch, nowFn: () => now });
  const second = await fetchLatestAppVersion({ env: {}, fetchImpl: mockFetch, nowFn: () => now + 30_000 });
  assert.equal(calls, 1);
  assert.equal(first.body.latest_version_code, 74);
  assert.equal(second.body.latest_version_code, 74);

  // Cache expires after 60s and fails open (serves stale cache or empty payload, never throws).
  resetVersionCacheForTests();
  const offline = await fetchLatestAppVersion({
    env: {},
    fetchImpl: async () => new Response('rate limit', { status: 403 }),
    nowFn: () => now,
  });
  assert.equal(offline.status, 200);
  assert.equal(offline.body.force_update, false);
  assert.equal(offline.body.apk_url, '');
});

test('extractExplicitUserNotes, jargon filter, and humanizeReleaseNotes cache per tag and fallback safely', async () => {
  resetVersionCacheForTests();

  // Explicit HTML comment markers
  const fromMarker = extractExplicitUserNotes([
    '<!-- user-notes -->',
    '- Watch Desk scroll websites live',
    '- Smoother animations across the app',
    '<!-- /user-notes -->',
    '## Developer Notes',
    '- Refactored ViewModel and SSE parser',
  ].join('\n'));
  assert.deepEqual(fromMarker, [
    'Watch Desk scroll websites live',
    'Smoother animations across the app',
  ]);

  // Explicit "## What's New" section
  const fromHeading = extractExplicitUserNotes([
    '## What\'s New',
    '- Faster replies when browsing pages',
    '- Take control of Desk anytime',
    '## Technical',
    '- HTTP 502 retry tweak',
  ].join('\n'));
  assert.deepEqual(fromHeading, [
    'Faster replies when browsing pages',
    'Take control of Desk anytime',
  ]);

  // Strict jargon filter rejects developer terms
  assert.equal(isCleanHumanBullet('Watch Desk scroll through websites live'), true);
  assert.equal(isCleanHumanBullet('Upgraded Steel WebRTC SSE endpoint in ViewModel'), false);
  assert.equal(isCleanHumanBullet('Fixed PR #42 commit 9f8a7b6c in DeskScreen.kt'), false);
  assert.equal(isCleanHumanBullet('Updated Groq API JSON schema'), false);

  // Empty release body falls back to friendly default bullets
  const emptyRes = await humanizeReleaseNotes('', { tagName: 'v0.10.10+77' });
  assert.deepEqual(emptyRes, DEFAULT_WHATS_NEW_FALLBACK);

  // Raw technical notes get rewritten once via LLM and cached per tag
  let llmCalls = 0;
  const mockLlmFetch = async (url) => {
    llmCalls += 1;
    assert.ok(url.includes('groq.com'));
    return new Response(JSON.stringify({
      choices: [{
        message: {
          content: JSON.stringify({
            bullets: [
              'Watch Desk scroll and click through websites live',
              'Take control anytime to sign in or tap pages yourself',
              'Upgraded WebRTC API endpoint', // should be stripped by jargon filter
            ],
          }),
        },
      }],
    }), { status: 200 });
  };
  const first = await humanizeReleaseNotes(
    'feat: steel sessions api webrtc + DeskScreen.kt compose viewmodel',
    { tagName: 'v0.10.11+78', env: { GROQ_API_KEY: 'test-key' }, fetchImpl: mockLlmFetch },
  );
  const second = await humanizeReleaseNotes(
    'different raw body ignored due to tag cache',
    { tagName: 'v0.10.11+78', env: { GROQ_API_KEY: 'test-key' }, fetchImpl: mockLlmFetch },
  );
  assert.equal(llmCalls, 1);
  assert.deepEqual(first, [
    'Watch Desk scroll and click through websites live',
    'Take control anytime to sign in or tap pages yourself',
  ]);
  assert.deepEqual(second, first);

  // fetchLatestAppVersion returns both whats_new and release_notes identically
  resetVersionCacheForTests();
  const ver = await fetchLatestAppVersion({
    env: {},
    fetchImpl: async () => new Response(JSON.stringify({
      tag_name: 'v0.10.12+79',
      body: '## What\'s New\n- Faster camera commands\n- Cleaner sidebar spacing',
      assets: [{ name: 'Mimore.apk', browser_download_url: 'https://github.com/akshitonmars/Mimore/releases/download/v0.10.12+79/Mimore.apk' }],
    }), { status: 200 }),
  });
  assert.deepEqual(ver.body.whats_new, ['Faster camera commands', 'Cleaner sidebar spacing']);
  assert.deepEqual(ver.body.release_notes, ver.body.whats_new);
});
