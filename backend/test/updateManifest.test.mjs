import test from 'node:test';
import assert from 'node:assert/strict';
import { buildUpdateManifest } from '../api/v1/_lib/updateManifest.js';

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
