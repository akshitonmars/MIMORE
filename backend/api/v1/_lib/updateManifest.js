const PLAY_STORE_URL = 'https://play.google.com/store/apps/details?id=com.mimore.app';

function positiveInteger(value, fallback = null) {
  const parsed = Number.parseInt(String(value ?? ''), 10);
  return Number.isSafeInteger(parsed) && parsed > 0 ? parsed : fallback;
}

function booleanValue(value) {
  return ['1', 'true', 'yes', 'on'].includes(String(value ?? '').trim().toLowerCase());
}

function safeHttpsUrl(value) {
  try {
    const url = new URL(String(value ?? '').trim());
    return url.protocol === 'https:' ? url.toString() : null;
  } catch {
    return null;
  }
}

export function buildUpdateManifest({ env = process.env, query = {} } = {}) {
  const distribution = String(query.distribution ?? 'direct').trim().toLowerCase();
  if (!['direct', 'play'].includes(distribution)) {
    return { status: 400, body: { error: 'distribution must be direct or play' } };
  }

  const installedVersionCode = positiveInteger(query.versionCode, 0);
  if (!installedVersionCode) {
    return { status: 400, body: { error: 'A positive versionCode query parameter is required' } };
  }

  const latestVersionCode = positiveInteger(env.MIMORE_ANDROID_LATEST_VERSION_CODE);
  const minimumSupportedVersionCode = positiveInteger(
    env.MIMORE_ANDROID_MIN_SUPPORTED_VERSION_CODE,
    1,
  );
  if (!latestVersionCode) {
    return {
      status: 503,
      body: { error: 'Android update service is not configured' },
    };
  }
  if (minimumSupportedVersionCode > latestVersionCode) {
    return {
      status: 503,
      body: { error: 'Android update service has an invalid version configuration' },
    };
  }

  const updateAvailable = latestVersionCode > installedVersionCode;
  const forceUpdate = installedVersionCode < minimumSupportedVersionCode
    || (updateAvailable && booleanValue(env.MIMORE_ANDROID_FORCE_UPDATE));
  const apkUrl = safeHttpsUrl(env.MIMORE_ANDROID_APK_URL);
  const playStoreUrl = safeHttpsUrl(env.MIMORE_ANDROID_PLAY_STORE_URL) || PLAY_STORE_URL;
  const apkSha256 = String(env.MIMORE_ANDROID_APK_SHA256 ?? '').trim().toLowerCase();

  if (distribution === 'direct' && updateAvailable && !apkUrl) {
    return {
      status: 503,
      body: { error: 'Direct APK update is not ready yet' },
    };
  }

  if (distribution === 'direct' && updateAvailable && !/^[a-f0-9]{64}$/.test(apkSha256)) {
    return {
      status: 503,
      body: { error: 'Direct APK update is missing its SHA-256 checksum' },
    };
  }

  return {
    status: 200,
    body: {
      ok: true,
      platform: 'android',
      package_name: 'com.mimore.app',
      channel: String(env.MIMORE_ANDROID_RELEASE_CHANNEL || 'stable').trim().toLowerCase(),
      distribution,
      installed_version_code: installedVersionCode,
      latest_version_code: latestVersionCode,
      latest_version_name: String(env.MIMORE_ANDROID_LATEST_VERSION_NAME || '').trim(),
      minimum_supported_version_code: minimumSupportedVersionCode,
      update_available: updateAvailable,
      force_update: forceUpdate,
      release_notes: String(env.MIMORE_ANDROID_RELEASE_NOTES || '').trim(),
      download_url: distribution === 'direct' && updateAvailable ? apkUrl : null,
      download_sha256: distribution === 'direct' && updateAvailable && /^[a-f0-9]{64}$/.test(apkSha256)
        ? apkSha256
        : null,
      play_store_url: distribution === 'play' && updateAvailable ? playStoreUrl : null,
      checked_at: new Date().toISOString(),
    },
  };
}
