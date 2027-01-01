import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildStreamPromptContext,
  detectHumanHandoff,
  extractExplicitUrlFromMessage,
  extractFollowUpsAndCleanMarkdown,
  getResearchModeConfig,
  isLoginOrCredentialRequest,
  isPassiveRefusalText,
  isPureVisualRequest,
  normalizeDeskAction,
  normalizeDeskChatResponse,
  normalizeDeskStreamDecision,
  normalizeTaskMode,
  normalizeWatchEvaluation,
  rankCandidateUrls,
  resolveDeskChargeKey,
  runDeskChatStreamLoop,
  sanitizeAttachedImages,
  sanitizeThreadTitle,
  stripTrailingSourcesSection,
} from '../api/v1/_lib/deskEngine.js';
import {
  extractUrlsFromText,
  searchWithGeminiGrounding,
} from '../api/v1/_lib/webEngine.js';
import {
  buildHighlightPulseScript,
  buildViewerUrls,
  detectBotChallenge,
  fetchSteelScrape,
  parseSteelScrapeResponse,
  pauseLiveSession,
  pickInteractiveExploreTarget,
  registerLiveSession,
  releaseLiveSession,
  resumeLiveSession,
  unregisterLiveSession,
  waitWhileSessionPaused,
} from '../api/v1/_lib/steelBrowser.js';
import {
  CF_MIN_INTERVAL_MS,
  detectBlockedOrLoginPage,
  extractSearchQueryFromUrl,
  fetchCloudflareSnapshot,
  filterRelevantLinks,
  htmlToMarkdownAndLinks,
  isSafePublicHttpUrl,
  isSearchEngineUrl,
  parseCloudflareSnapshotResponse,
  resetCfRateLimitForTests,
  truncateMarkdown,
} from '../api/v1/_lib/cloudflareBrowser.js';
import { evaluateUsageSnapshot, toFlatUsageSummary } from '../api/v1/_lib/usagePolicy.js';

test('detectHumanHandoff catches captcha, login, OTP, and checkout pages', () => {
  assert.ok(detectHumanHandoff({ visibleText: 'Please verify you are human via reCAPTCHA' }));
  assert.ok(detectHumanHandoff({ visibleText: 'Enter your OTP code to continue' }));
  assert.ok(detectHumanHandoff({ url: 'https://shop.example.com/checkout/payment' }));
  assert.equal(
    detectHumanHandoff({
      url: 'https://example.com/phones/redmi-note-14',
      title: 'Redmi Note 14 Specs',
      visibleText: 'Price ₹21,999 · 5500mAh battery · AMOLED 120Hz',
    }),
    null,
  );
});

test('normalizeDeskAction forces pause_for_user when handoff is triggered', () => {
  const res = normalizeDeskAction(
    { action: 'click', target_id: '#1', status_line: 'Clicking buy' },
    { handoffReason: 'Needs your tap — login, OTP, CAPTCHA, or checkout detected.' },
  );
  assert.equal(res.action, 'pause_for_user');
  assert.equal(res.target_id, null);
  assert.ok(res.pause_reason.includes('Needs your tap'));
});

test('normalizeDeskAction preserves result_card and sanitizes unsafe URLs', () => {
  const done = normalizeDeskAction(
    {
      action: 'compare',
      status_line: 'Comparing 2 tabs',
      result_card: {
        title: 'Phone Comparison',
        summary: 'Redmi leads on battery; Moto leads on software.',
        highlights: ['Redmi: 5500mAh', 'Moto: clean UI'],
        sources: [
          { title: 'Redmi', url: 'https://example.com/redmi' },
          { title: 'Bad', url: 'javascript:alert(1)' },
        ],
      },
    },
    { fallbackUrl: 'https://example.com/redmi' },
  );
  assert.equal(done.action, 'compare');
  assert.equal(done.result_card.sources.length, 1);
  assert.equal(done.result_card.highlights.length, 2);
});

test('normalizeWatchEvaluation clamps fields cleanly', () => {
  const ev = normalizeWatchEvaluation({
    triggered: true,
    headline: 'Price dropped to ₹23,999',
    summary: 'Below your ₹25,000 target.',
  });
  assert.equal(ev.triggered, true);
  assert.equal(ev.headline, 'Price dropped to ₹23,999');
});

test('normalizeDeskChatResponse handles chat, browser_action, create_watch, and pause_for_user', () => {
  const chat = normalizeDeskChatResponse({
    mode: 'chat',
    reply: 'Moto Edge has the cleaner UI and IP68 rating.',
  });
  assert.equal(chat.mode, 'chat');
  assert.equal(chat.action, 'done');
  assert.equal(chat.target_id, null);

  const watch = normalizeDeskChatResponse({
    mode: 'browser_action',
    action: 'create_watch',
    url: 'https://www.flipkart.com/moto-edge',
    watch_condition: 'Price drops below ₹20,000',
    watch_interval_minutes: 180,
    thinking_step: 'Setting up price watch…',
    reply: 'Got it — watching Flipkart every 3h.',
  });
  assert.equal(watch.mode, 'browser_action');
  assert.equal(watch.action, 'create_watch');
  assert.equal(watch.watch_interval_minutes, 180);

  const paused = normalizeDeskChatResponse(
    { mode: 'browser_action', action: 'click', target_id: '#3' },
    { handoffReason: 'Needs your tap — login, OTP, or CAPTCHA.', fallbackUrl: 'https://shop.example.com/login' },
  );
  assert.equal(paused.action, 'pause_for_user');
  assert.equal(paused.target_id, null);
});

test('isSafePublicHttpUrl rejects local, private, and non-http URLs', () => {
  assert.equal(isSafePublicHttpUrl('https://www.flipkart.com/search?q=phone'), true);
  assert.equal(isSafePublicHttpUrl('http://127.0.0.1/admin'), false);
  assert.equal(isSafePublicHttpUrl('http://169.254.169.254/latest/meta-data'), false);
  assert.equal(isSafePublicHttpUrl('http://192.168.1.10/status'), false);
  assert.equal(isSafePublicHttpUrl('http://localhost:3000'), false);
  assert.equal(isSafePublicHttpUrl('javascript:alert(1)'), false);
});

test('truncateMarkdown, filterRelevantLinks, and parseCloudflareSnapshotResponse normalize cleanly', () => {
  const longMd = `${'# Heading\n\n'}${'word '.repeat(3000)}`;
  const truncated = truncateMarkdown(longMd, 1000);
  assert.ok(truncated.length <= 1040);
  assert.ok(truncated.endsWith('[…truncated]'));

  const links = filterRelevantLinks(
    [
      { text: 'Privacy Policy', href: '/privacy' },
      { text: 'Moto Edge 60 Pro Specs', href: '/products/moto-edge-60-pro' },
      { text: 'Hero Image', href: 'https://cdn.example.com/hero.jpg' },
      { text: 'Duplicate', href: '/products/moto-edge-60-pro#top' },
      'https://example.com/reviews/moto-edge-60-pro',
    ],
    'https://example.com/search',
  );
  assert.equal(links.length, 3);
  assert.equal(links[0].url, 'https://example.com/products/moto-edge-60-pro');

  const parsed = parseCloudflareSnapshotResponse(
    {
      success: true,
      result: {
        title: 'Moto Edge 60',
        markdown: '# Moto Edge 60\nPrice ₹24,999',
        screenshot: 'data:image/jpeg;base64,/9j/4AAQSkZJRg==',
        links: [{ text: 'Full specs', href: 'https://example.com/specs' }],
      },
    },
    'https://example.com/moto',
    200,
  );
  assert.equal(parsed.ok, true);
  assert.equal(parsed.screenshot_base64, '/9j/4AAQSkZJRg==');
  assert.equal(parsed.links.length, 1);
});

test('detectBlockedOrLoginPage and fetchCloudflareSnapshot handle 403/429/CAPTCHA gracefully', async () => {
  assert.equal(detectBlockedOrLoginPage({ httpStatus: 403 }).needs_user_browser, true);
  assert.equal(detectBlockedOrLoginPage({ httpStatus: 429 }).needs_user_browser, true);
  assert.equal(
    detectBlockedOrLoginPage({ title: 'Just a moment...', markdown: 'Checking your browser before accessing example.com' }).needs_user_browser,
    true,
  );

  const mock429 = await fetchCloudflareSnapshot('https://example.com/item', {
    env: { CLOUDFLARE_ACCOUNT_ID: 'acc_123', CLOUDFLARE_API_TOKEN: 'tok_123' },
    fetchImpl: async () => new Response(JSON.stringify({ success: false, errors: [{ message: 'Rate limited' }] }), { status: 429 }),
    preferHttpIfRateLimited: false,
  });
  assert.equal(mock429.ok, false);
  assert.equal(mock429.needs_user_browser, true);
  assert.equal(mock429.fallback_url, 'https://example.com/item');

  resetCfRateLimitForTests();
  const mockAuth403 = await fetchCloudflareSnapshot('https://example.com/item', {
    env: { CLOUDFLARE_ACCOUNT_ID: 'acc_123', CLOUDFLARE_API_TOKEN: 'bad_tok' },
    fetchImpl: async () => new Response(JSON.stringify({ success: false, errors: [{ message: 'Authentication error' }] }), { status: 403 }),
    preferHttpIfRateLimited: false,
  });
  assert.equal(mockAuth403.ok, false);
  assert.equal(mockAuth403.needs_user_browser, false);
  assert.ok(mockAuth403.error.includes('API token'));

  resetCfRateLimitForTests();
  const mockTimeout = await fetchCloudflareSnapshot('https://example.com/slow', {
    env: { CLOUDFLARE_ACCOUNT_ID: 'acc_123', CLOUDFLARE_API_TOKEN: 'tok_123' },
    preferHttpIfRateLimited: false,
    fetchImpl: async () => {
      const e = new Error('The operation was aborted due to timeout');
      e.name = 'TimeoutError';
      throw e;
    },
  });
  assert.equal(mockTimeout.ok, false);
  assert.equal(mockTimeout.status, 504);
});

test('cloudflareBrowser blocks search engines, paces 1 req/10.5s, and falls back to HTTP on 429', async () => {
  assert.equal(isSearchEngineUrl('https://html.duckduckgo.com/html/?q=moto+edge+60'), true);
  assert.equal(isSearchEngineUrl('https://www.google.com/search?q=redmi+note+14'), true);
  assert.equal(isSearchEngineUrl('https://www.gsmarena.com/motorola_edge_60-12345.php'), false);
  assert.equal(extractSearchQueryFromUrl('https://html.duckduckgo.com/html/?q=moto+edge+60'), 'moto edge 60');

  const redirectRes = await fetchCloudflareSnapshot('https://html.duckduckgo.com/html/?q=moto+edge+60', {
    env: { CLOUDFLARE_ACCOUNT_ID: 'acc_123', CLOUDFLARE_API_TOKEN: 'tok_123' },
  });
  assert.equal(redirectRes.ok, false);
  assert.equal(redirectRes.redirect_to_search, true);
  assert.equal(redirectRes.search_query, 'moto edge 60');

  // Verify htmlToMarkdownAndLinks extracts readable specs cleanly.
  const extracted = htmlToMarkdownAndLinks(
    '<html><head><title>Redmi Note 14 Pro Specs</title></head><body><h1>Redmi Note 14 Pro</h1><p>5500mAh battery</p><a href="/compare">Compare phones</a></body></html>',
    'https://www.gsmarena.com/redmi_note_14_pro.php',
  );
  assert.equal(extracted.title, 'Redmi Note 14 Pro Specs');
  assert.ok(extracted.markdown.includes('5500mAh battery'));
  assert.equal(extracted.links[0].url, 'https://www.gsmarena.com/compare');

  // Verify 10.5s pacing triggers HTTP fallback on second rapid call.
  resetCfRateLimitForTests();
  let cfCalls = 0;
  let httpFallbackCalls = 0;
  const fakeNowBase = 1_700_000_000_000;
  const first = await fetchCloudflareSnapshot('https://www.gsmarena.com/page1.php', {
    env: { CLOUDFLARE_ACCOUNT_ID: 'acc_123', CLOUDFLARE_API_TOKEN: 'tok_123' },
    nowFn: () => fakeNowBase,
    fetchImpl: async () => {
      cfCalls += 1;
      return new Response(JSON.stringify({ success: true, result: { title: 'Page 1', markdown: '# Page 1\nDetails', links: [] } }), { status: 200 });
    },
    httpFallbackImpl: async () => {
      httpFallbackCalls += 1;
      return { ok: true, url: 'https://www.gsmarena.com/page2.php', title: 'Page 2', markdown: 'Fallback markdown', links: [], screenshot_base64: '', source: 'http_fallback' };
    },
  });
  assert.equal(first.ok, true);
  assert.equal(cfCalls, 1);
  assert.equal(httpFallbackCalls, 0);

  const second = await fetchCloudflareSnapshot('https://www.gsmarena.com/page2.php', {
    env: { CLOUDFLARE_ACCOUNT_ID: 'acc_123', CLOUDFLARE_API_TOKEN: 'tok_123' },
    nowFn: () => fakeNowBase + 3000, // < CF_MIN_INTERVAL_MS
    fetchImpl: async () => {
      cfCalls += 1;
      throw new Error('Should not hit CF within pacing window');
    },
    httpFallbackImpl: async () => {
      httpFallbackCalls += 1;
      return { ok: true, url: 'https://www.gsmarena.com/page2.php', title: 'Page 2', markdown: 'Fallback markdown', links: [], screenshot_base64: '', source: 'http_fallback' };
    },
  });
  assert.equal(second.ok, true);
  assert.equal(second.source, 'http_fallback');
  assert.equal(cfCalls, 1);
  assert.equal(httpFallbackCalls, 1);

  // Verify HTTP 429 automatically falls back to HTTP fetch instead of aborting.
  const third = await fetchCloudflareSnapshot('https://www.gsmarena.com/page3.php', {
    env: { CLOUDFLARE_ACCOUNT_ID: 'acc_123', CLOUDFLARE_API_TOKEN: 'tok_123' },
    nowFn: () => fakeNowBase + CF_MIN_INTERVAL_MS + 500,
    fetchImpl: async () => new Response(JSON.stringify({ success: false, errors: [{ message: 'Rate limited' }] }), { status: 429 }),
    httpFallbackImpl: async () => {
      httpFallbackCalls += 1;
      return { ok: true, url: 'https://www.gsmarena.com/page3.php', title: 'Page 3', markdown: 'Recovered via HTTP', links: [], screenshot_base64: '', source: 'http_fallback' };
    },
  });
  assert.equal(third.ok, true);
  assert.equal(third.source, 'http_fallback');
  assert.equal(httpFallbackCalls, 2);
});

test('steelBrowser parses screenshot URL/data URI, falls back to CF when key missing, and handles 429 cleanly', async () => {
  const parsedDataUri = await parseSteelScrapeResponse(
    {
      content: { markdown: '# Kasol Trip\nVolvo fare ₹1,300' },
      metadata: { title: 'Kasol Guide', canonical: 'https://travel.example.com/kasol', statusCode: 200 },
      links: [{ url: 'https://travel.example.com/hostels', text: 'Best Hostels' }],
      screenshot: 'data:image/jpeg;base64,/9j/4AAQSkZJRg==',
    },
    'https://travel.example.com/kasol',
  );
  assert.equal(parsedDataUri.ok, true);
  assert.equal(parsedDataUri.source, 'steel');
  assert.equal(parsedDataUri.screenshot_base64, '/9j/4AAQSkZJRg==');
  assert.equal(parsedDataUri.links.length, 1);

  // Screenshot URL is downloaded & base64-encoded cleanly.
  const parsedUrlSs = await parseSteelScrapeResponse(
    {
      content: { markdown: '# Example\nHello' },
      metadata: { title: 'Example' },
      links: [],
      screenshot: { url: 'https://app.steel.dev/files/screenshots/abc.jpg' },
    },
    'https://example.com',
    {
      apiKey: 'steel_test_key',
      fetchImpl: async (u, opts) => {
        assert.equal(opts.headers['steel-api-key'], 'steel_test_key');
        return new Response(Buffer.from('fake_jpeg_bytes'), { status: 200, headers: { 'content-type': 'image/jpeg' } });
      },
    },
  );
  assert.equal(parsedUrlSs.screenshot_base64, Buffer.from('fake_jpeg_bytes').toString('base64'));

  // Missing STEEL_API_KEY silently falls back to Cloudflare.
  let cfCalled = 0;
  const noKeyRes = await fetchSteelScrape('https://example.com', {
    env: {},
    cloudflareFallbackImpl: async (url) => {
      cfCalled += 1;
      return { ok: true, url, title: 'CF', markdown: 'From CF', links: [], screenshot_base64: '', source: 'cloudflare' };
    },
  });
  assert.equal(cfCalled, 1);
  assert.equal(noKeyRes.source, 'cloudflare');

  // Search engine URL redirects to fast search API.
  const searchRedirect = await fetchSteelScrape('https://html.duckduckgo.com/html/?q=kasol+bus+fare', {
    env: { STEEL_API_KEY: 'steel_key' },
  });
  assert.equal(searchRedirect.ok, false);
  assert.equal(searchRedirect.redirect_to_search, true);

  // HTTP 429 retries once if retry-after is small, then falls back cleanly to HTTP fetch.
  let steelCalls = 0;
  let httpCalls = 0;
  const rateRes = await fetchSteelScrape('https://www.gsmarena.com/moto.php', {
    env: { STEEL_API_KEY: 'steel_key' },
    sleepFn: async () => {},
    fetchImpl: async () => {
      steelCalls += 1;
      return new Response(JSON.stringify({ message: 'Rate limited' }), { status: 429, headers: { 'retry-after': '1' } });
    },
    httpFallbackImpl: async (url) => {
      httpCalls += 1;
      return { ok: true, url, title: 'Moto', markdown: 'Fallback HTTP markdown', links: [], screenshot_base64: '', source: 'http_fallback' };
    },
  });
  assert.equal(steelCalls, 2);
  assert.equal(httpCalls, 1);
  assert.equal(rateRes.ok, true);
  assert.equal(rateRes.source, 'http_fallback');
});

test('runDeskChatStreamLoop runs multi-wave Deep Research (Wave 1 + Wave 2), streams frames, rejects passive refusals, and charges quota once', async () => {
  const events = [];
  let chargeCount = 0;
  let chargedSteps = 0;
  let llmCallCount = 0;
  const searches = [];
  const httpReads = [];
  const steelReads = [];

  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'Plan a 3-day Kasol trip under ₹6,000 with live bus fares & hostels' }],
    taskMode: 'deep',
    emit: (type, data) => events.push({ type, data }),
    wave1HttpLimit: 4,
    wave1SteelLimit: 2,
    wave2HttpLimit: 2,
    wave2SteelLimit: 1,
    wave3HttpLimit: 2,
    wave3SteelLimit: 1,
    onChargeQuota: async (steps) => {
      chargeCount += 1;
      chargedSteps = steps;
      return true;
    },
    searchWeb: async (q) => {
      searches.push(q);
      return {
        provider: 'gemini_grounding',
        summary: `Findings for ${q}`,
        sources: [
          { title: `Guide ${searches.length}A`, url: `https://travel.example.com/guide-${searches.length}`, domain: 'travel.example.com', snippet: 'Details' },
          { title: `Hostel ${searches.length}B`, url: `https://www.zostel.com/kasol-${searches.length}`, domain: 'zostel.com', snippet: 'Dorm ₹899' },
        ],
      };
    },
    fetchHttp: async (url) => {
      httpReads.push(url);
      return { ok: true, url, title: 'Travel Page', markdown: `Markdown content for ${url} `.repeat(10), links: [], source: 'http_fallback' };
    },
    fetchSnapshot: async (url) => {
      steelReads.push(url);
      return {
        ok: true,
        url,
        title: 'Zostel Kasol',
        screenshot_base64: 'ZmFrZV9qcGVn',
        markdown: '# Zostel Kasol\nDorm bed ₹899/night',
        links: [],
        source: 'steel',
      };
    },
    callLlm: async ({ userPrompt }) => {
      llmCallCount += 1;
      if (llmCallCount === 1) {
        return {
          parsed: {
            thread_title: 'Kasol 3-Day Budget Trip',
            mode: 'research',
            queries: [
              'Delhi to Kasol HRTC Volvo bus fare 2026',
              'Kasol hostels under 1500 per night',
              'Kasol weather forecast next 3 days',
              'Kasol food and local bus budget',
              'Bhuntar to Kasol bus timings',
              'Best budget cafes Kasol',
            ],
            checklist: ['Bus fares', '2 specific hostels under ₹1,500', 'Weather forecast', 'Food budget'],
          },
        };
      }
      if (llmCallCount === 2) {
        assert.ok(userPrompt.includes('CHECKLIST'));
        return {
          parsed: {
            mode: 'research',
            complete: false,
            missing_items: ['Exact HRTC ordinary bus fare'],
            followup_queries: ['HRTC ordinary bus fare Delhi Bhuntar Kasol'],
          },
        };
      }
      return {
        parsed: {
          mode: 'research',
          complete: false,
          missing_items: ['Confirm rain forecast'],
          followup_queries: ['Kasol IMD weather rainfall alert 2026'],
        },
      };
    },
    callSynthesis: async ({ userPrompt }) => {
      assert.ok(userPrompt.includes('EVIDENCE_LEDGER'));
      assert.ok(userPrompt.includes('NUMBERED_SOURCES'));
      return {
        text: '> Zostel Kasol + HRTC Volvo fits cleanly under ==₹6,000==.\n\n## 3-Day Kasol Plan\n\n| Item | Cost |\n| :--- | :--- |\n| Volvo bus | ₹1,300 [1] |\n| Zostel Kasol | ₹899/night [2] |\n\n## Sources Ledger\n- https://should-be-stripped.example.com\n<!--FOLLOW_UPS: ["Compare Kasol vs Tosh budget", "Build a day-by-day packing list"]-->',
      };
    },
  });

  assert.equal(chargeCount, 1);
  assert.ok(chargedSteps >= 5);
  assert.equal(searches.length, 8); // 6 Wave 1 + 1 Wave 2 + 1 Wave 3
  assert.ok(httpReads.length >= 4);
  assert.ok(steelReads.length >= 2);
  const types = events.map((e) => e.type);
  assert.ok(types.includes('frame'));
  assert.ok(types.includes('tab_update'));
  const doneEv = events[events.length - 1].data;
  assert.equal(doneEv.task_mode, 'deep');
  assert.equal(doneEv.thread_title, 'Kasol 3-Day Budget Trip');
  assert.deepEqual(doneEv.follow_ups, ['Compare Kasol vs Tosh budget', 'Build a day-by-day packing list']);
  assert.ok(!doneEv.reply_markdown.includes('Sources Ledger'));
  assert.ok(!doneEv.reply_markdown.includes('FOLLOW_UPS'));
  assert.ok(doneEv.live_pages_count >= 1);
  assert.equal(types[types.length - 1], 'done');
  assert.ok(events[events.length - 1].data.reply_markdown.includes('Zostel Kasol'));
  assert.equal(events[events.length - 1].data.quota_charged, true);

  // Verify passive refusal text detector catches punt phrases & forces research mode.
  assert.equal(isPassiveRefusalText("I haven't fetched the latest fares yet. Just let me know to proceed!"), true);
  assert.equal(isPassiveRefusalText('I can perform a quick web search if you would like.'), true);
  assert.equal(isPassiveRefusalText('Zostel Kasol dorms start at ₹899/night.'), false);

  const ranked = rankCandidateUrls([
    { url: 'https://www.instagram.com/kasol', title: 'IG' },
    { url: 'https://www.zostel.com/zostel/kasol/', title: 'Zostel Kasol' },
    { url: 'https://html.duckduckgo.com/html/?q=kasol', title: 'DDG' },
  ]);
  assert.equal(ranked.length, 2);
  assert.equal(ranked[0].url, 'https://www.zostel.com/zostel/kasol/');

  const nowMs = Date.parse('2026-12-29T06:00:00.000Z');
  const snap = evaluateUsageSnapshot({
    nowMs,
    timeZone: 'Asia/Kolkata',
    events: [
      { client_request_id: 'a', status: 'completed', steps_used: 3, started_at: '2026-12-29T05:10:00.000Z' },
      { client_request_id: 'b', status: 'completed', steps_used: 2, started_at: '2026-12-29T05:20:00.000Z' },
      { client_request_id: 'c', status: 'completed', steps_used: 4, started_at: '2026-12-29T05:30:00.000Z' },
      { client_request_id: 'f', status: 'failed', steps_used: 2, started_at: '2026-12-29T05:40:00.000Z' },
    ],
  });
  const flat = toFlatUsageSummary({ uid: 'u1', serverUserId: 's1', snapshot: snap });
  assert.equal(snap.hourlyUsed, 3);
  assert.equal(snap.dailyUsed, 3);
  assert.equal(snap.failedTasks, 1);
  assert.ok(flat.daily_reset_at.endsWith('Z'));
  assert.equal(flat.next_unlock_at, '2026-12-29T06:10:00.000Z');
});

test('runDeskChatStreamLoop emits handoff on blocked seedUrl, answers direct chat, and skips quota on outage', async () => {
  const handoffEvents = [];
  let handoffCharge = 0;
  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'Open my bank statement' }],
    seedUrl: 'https://portal.example.com/login',
    emit: (type, data) => handoffEvents.push({ type, data }),
    onChargeQuota: async () => {
      handoffCharge += 1;
      return true;
    },
    fetchSnapshot: async (url) => ({
      ok: false,
      needs_user_browser: true,
      reason: 'Sign in required.',
      fallback_url: url,
      url,
      title: 'Sign In',
      screenshot_base64: 'c2lnbmlu',
      markdown: '',
      links: [],
    }),
  });
  assert.equal(handoffCharge, 0);
  assert.ok(handoffEvents.some((e) => e.type === 'handoff'));
  assert.equal(handoffEvents[handoffEvents.length - 1].data.quota_charged, false);

  const chatEvents = [];
  let searchCalls = 0;
  let chatCharge = 0;
  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'What is 15% of 200?' }],
    emit: (type, data) => chatEvents.push({ type, data }),
    onChargeQuota: async () => {
      chatCharge += 1;
      return true;
    },
    searchWeb: async () => {
      searchCalls += 1;
      return null;
    },
    callLlm: async () => ({
      parsed: { mode: 'chat', reply_markdown: '15% of 200 is **30**.' },
    }),
  });
  assert.equal(searchCalls, 0);
  assert.equal(chatCharge, 1);
  assert.equal(chatEvents[chatEvents.length - 1].data.reply_markdown, '15% of 200 is **30**.');

  const errEvents = [];
  let errCharge = 0;
  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'Check live news today' }],
    emit: (type, data) => errEvents.push({ type, data }),
    onChargeQuota: async () => {
      errCharge += 1;
      return true;
    },
    searchWeb: async () => null,
    callLlm: async () => ({
      parsed: { mode: 'research', queries: ['latest news'], checklist: ['Headlines'] },
    }),
  });
  assert.equal(errCharge, 0);
  assert.equal(errEvents[errEvents.length - 1].data.error, true);
  assert.equal(errEvents[errEvents.length - 1].data.quota_charged, false);
});

test('searchWithGeminiGrounding extracts chunks + inline URLs, skips thought parts, resolves Vertex redirects, and omits responseSchema', async () => {
  const inline = extractUrlsFromText('See https://www.hrtc.gov.in/fares, and https://www.accuweather.com/manali.');
  assert.deepEqual(inline, ['https://www.hrtc.gov.in/fares', 'https://www.accuweather.com/manali']);

  let capturedBody = null;
  const res = await searchWithGeminiGrounding(
    'Manali weekend weather HRTC Volvo bus fare',
    { GEMINI_API_KEY: 'test_gem_key' },
    {
      maxSources: 5,
      concise: false,
      fetchImpl: async (url, opts) => {
        if (String(url).includes('generativelanguage.googleapis.com')) {
          assert.ok(String(url).includes('gemini-3.5-flash-lite'));
          capturedBody = JSON.parse(opts.body);
          return new Response(
            JSON.stringify({
              candidates: [
                {
                  content: {
                    parts: [
                      { thought: true, text: 'Internal thought https://ignored.example.com' },
                      { text: 'Manali weekend highs ~10°C. HRTC Volvo fare is ₹1,400–₹1,700. Details: https://www.hrtc.gov.in/volvo' },
                    ],
                  },
                  groundingMetadata: {
                    groundingChunks: [
                      {
                        web: {
                          uri: 'https://vertexaisearch.cloud.google.com/grounding-api-redirect/AUZIYQ123',
                          title: 'AccuWeather Manali',
                        },
                      },
                    ],
                  },
                },
              ],
            }),
            { status: 200 },
          );
        }
        // Vertex redirect resolution
        return new Response(null, {
          status: 302,
          headers: { location: 'https://www.accuweather.com/en/in/manali/weather-forecast' },
        });
      },
    },
  );

  assert.ok(capturedBody);
  assert.deepEqual(capturedBody.tools, [{ google_search: {} }]);
  assert.equal(capturedBody.generationConfig.responseSchema, undefined);
  assert.equal(capturedBody.generationConfig.responseMimeType, undefined);
  assert.ok(res);
  assert.ok(!res.summary.includes('Internal thought'));
  assert.equal(res.sources.length, 2);
  assert.equal(res.sources[0].url, 'https://www.accuweather.com/en/in/manali/weather-forecast');
  assert.equal(res.sources[1].url, 'https://www.hrtc.gov.in/volvo');
});

test('direct URL fast-path + login handoff opens target in Steel.dev without calling LLM or charging quota', async () => {
  assert.equal(
    extractExplicitUrlFromMessage('open sparksin.vercel.app and login I will tell you the password or email'),
    'https://sparksin.vercel.app',
  );
  assert.equal(
    isLoginOrCredentialRequest('open sparksin.vercel.app and login I will tell you the password or email'),
    true,
  );
  assert.equal(extractExplicitUrlFromMessage('Compare Moto Edge 60 vs Redmi Note 14 Pro'), '');
  assert.equal(isLoginOrCredentialRequest('Compare Moto Edge 60 vs Redmi Note 14 Pro'), false);

  const events = [];
  let llmCalls = 0;
  let steelUrl = '';
  let chargeCount = 0;

  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'open sparksin.vercel.app and login I will tell you the password or email' }],
    emit: (type, data) => events.push({ type, data }),
    callLlm: async () => {
      llmCalls += 1;
      throw new Error('LLM should NOT be called for direct login handoff');
    },
    onChargeQuota: async () => {
      chargeCount += 1;
      return true;
    },
    fetchSnapshot: async (url) => {
      steelUrl = url;
      return {
        ok: true,
        url: 'https://sparksin.vercel.app/',
        title: 'Sparksin — Sign In',
        screenshot_base64: 'c3BhcmtzaW4=',
        markdown: '# Sparksin\nSign in with email and password',
        links: [],
        source: 'steel',
      };
    },
  });

  assert.equal(steelUrl, 'https://sparksin.vercel.app');
  assert.equal(llmCalls, 0);
  assert.equal(chargeCount, 0);
  assert.ok(events.some((e) => e.type === 'frame'));
  assert.ok(events.some((e) => e.type === 'tab_update'));
  const handoff = events.find((e) => e.type === 'handoff');
  assert.ok(handoff);
  assert.ok(handoff.data.reason.includes("doesn't accept passwords"));
  assert.equal(events[events.length - 1].data.quota_charged, false);
});

test('quick vs deep config, thread_title, follow_ups stripping, and continuation task grouping', async () => {
  assert.equal(normalizeTaskMode('deep'), 'deep');
  assert.equal(normalizeTaskMode('DEEP'), 'deep');
  assert.equal(normalizeTaskMode('quick'), 'quick');
  assert.equal(normalizeTaskMode(undefined), 'quick');

  const quick = getResearchModeConfig('quick');
  const deep = getResearchModeConfig('deep');
  assert.equal(quick.enableWave2, false);
  assert.equal(quick.enableWave3, false);
  assert.equal(deep.enableWave2, true);
  assert.equal(deep.enableWave3, true);
  assert.ok(deep.budgetMs > 180000 && deep.budgetMs <= 240000);

  assert.equal(sanitizeThreadTitle('"Small Local LLMs (Late 2026)."'), 'Small Local LLMs (Late 2026)');
  assert.equal(sanitizeThreadTitle('', '"Compare the best small local LLMs for coding on 8GB RAM laptops"'), 'Compare the best small local');

  const cleaned = extractFollowUpsAndCleanMarkdown(
    '## Answer\nGreat pick.\n\n### References\n- [One](https://example.com/1)\n<!--FOLLOW_UPS: ["Check battery life", "Compare camera samples"]-->',
  );
  assert.ok(!cleaned.markdown.includes('References'));
  assert.ok(!cleaned.markdown.includes('FOLLOW_UPS'));
  assert.deepEqual(cleaned.followUps, ['Check battery life', 'Compare camera samples']);
  assert.equal(stripTrailingSourcesSection('Summary text.\n\n**Sources:**\n- https://a.com'), 'Summary text.');

  assert.deepEqual(
    resolveDeskChargeKey({ threadId: 42, turnId: 'abc', isContinuation: true }),
    { runKey: 'thread_42', isContinuation: true },
  );
  assert.deepEqual(
    resolveDeskChargeKey({ threadId: 0, turnId: 'xyz', isContinuation: false }),
    { runKey: 'turn_xyz', isContinuation: false },
  );

  // Quick mode runs strictly 1 wave (no gap-check Wave 2/3).
  let llmCalls = 0;
  let searches = 0;
  const events = [];
  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'Moto Edge 60 price in India' }],
    taskMode: 'quick',
    emit: (type, data) => events.push({ type, data }),
    callLlm: async () => {
      llmCalls += 1;
      return { parsed: { thread_title: 'Moto Edge 60 India Price', mode: 'research', queries: ['q1', 'q2', 'q3'], checklist: ['Price'] } };
    },
    searchWeb: async () => {
      searches += 1;
      return { provider: 'tavily', summary: '₹24,999', sources: [{ title: 'Flipkart', url: 'https://www.flipkart.com/moto', domain: 'flipkart.com' }] };
    },
    fetchHttp: async (u) => ({ ok: true, url: u, title: 'Flipkart', markdown: 'Moto Edge 60 ₹24,999 '.repeat(10), links: [], source: 'http_fallback' }),
    fetchSnapshot: async (u) => ({ ok: true, url: u, title: 'Flipkart', markdown: 'Moto Edge 60 ₹24,999', links: [], screenshot_base64: 'abc', source: 'steel' }),
    callSynthesis: async () => ({ text: '> Starts at ==₹24,999== [1].\n<!--FOLLOW_UPS: ["Compare with Redmi Note 14 Pro"]-->' }),
  });
  assert.equal(llmCalls, 1);
  assert.equal(searches, 3);
  const done = events[events.length - 1].data;
  assert.equal(done.task_mode, 'quick');
  assert.equal(done.thread_title, 'Moto Edge 60 India Price');
});

test('sanitizeAttachedImages filters invalid entries and forwards images to planner & synthesis', async () => {
  const valid = 'a'.repeat(64);
  const out = sanitizeAttachedImages([
    { data_base64: `data:image/png;base64,${valid}`, mime_type: 'image/png', name: 'shot.png' },
    { data_base64: 'short', mime_type: 'image/png' },
    { data_base64: `${valid}!@#`, mime_type: 'image/jpeg' },
    { data_base64: valid, mime_type: 'image/jpg', name: 'photo.jpg' },
  ]);
  assert.equal(out.length, 2);
  assert.equal(out[0].mime_type, 'image/png');
  assert.equal(out[0].data_base64, valid);
  assert.equal(out[1].mime_type, 'image/jpeg');

  assert.equal(isPureVisualRequest('see this'), true);
  assert.equal(isPureVisualRequest('What is this photo?'), true);
  assert.equal(isPureVisualRequest('Compare price of this phone in India'), false);

  let plannerGotImages = 0;
  let searchCalled = 0;
  const events = [];
  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'see this' }],
    taskMode: 'deep',
    images: [{ data_base64: valid, mime_type: 'image/jpeg', name: 'moon.jpg' }],
    emit: (type, data) => events.push({ type, data }),
    searchWeb: async () => {
      searchCalled += 1;
      throw new Error('Pure visual prompt must NEVER trigger unrelated web search');
    },
    callLlm: async ({ images }) => {
      plannerGotImages = images?.length || 0;
      return {
        parsed: {
          thread_title: 'Moon Behind Night Clouds',
          image_description: 'A glowing gibbous moon shining through thin dark clouds in a night sky.',
          subject: 'Moon behind clouds',
          needs_web_search: true, // even if model over-eagerly sets true, pure visual guard answers directly!
          reply_markdown: 'This photo shows the moon glowing behind thin clouds at night.',
          queries: ['should not run'],
        },
      };
    },
  });
  assert.equal(plannerGotImages, 1);
  assert.equal(searchCalled, 0);
  assert.equal(events.find((e) => e.type === 'step')?.data.status_text, 'Looking at your image');
  assert.equal(events[events.length - 1].data.reply_markdown, 'This photo shows the moon glowing behind thin clouds at night.');

  // Vision failure must return clean error instead of searching "see this"
  let fallbackSearchCalled = 0;
  const failEvents = [];
  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'see this' }],
    taskMode: 'deep',
    images: [{ data_base64: valid, mime_type: 'image/jpeg', name: 'moon.jpg' }],
    emit: (type, data) => failEvents.push({ type, data }),
    searchWeb: async () => {
      fallbackSearchCalled += 1;
      throw new Error('Must NOT search "see this" when vision fails');
    },
    callLlm: async () => { throw new Error('Vision API down'); },
    callSynthesis: async () => { throw new Error('Vision text fallback down'); },
  });
  assert.equal(fallbackSearchCalled, 0);
  assert.equal(failEvents[failEvents.length - 1].data.error, true);
  assert.equal(failEvents[failEvents.length - 1].data.quota_charged, false);
});

test('runDeskChatStreamLoop emits human copy with zero dev jargon and skips quota on abort', async () => {
  const stepTexts = [];
  const bannedRe = /\b(wave\s*\d|orthogonal|sweeping|cross-checking conflicting|verification checklist|quick scan|deep research)\b/i;
  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'Compare Moto Edge 60 vs Redmi Note 14 Pro' }],
    taskMode: 'deep',
    emit: (type, data) => {
      if (type === 'step') stepTexts.push(data.status_text);
    },
    callLlm: async ({ userPrompt }) => {
      if (userPrompt.includes('TASK_MODE:')) {
        return { parsed: { mode: 'research', queries: ['Moto Edge 60 specs', 'Redmi Note 14 Pro specs'], checklist: ['Battery'] } };
      }
      return { parsed: { complete: false, followup_queries: ['Moto Edge 60 India price'] } };
    },
    searchWeb: async () => ({
      provider: 'tavily',
      summary: 'Comparison',
      sources: [{ title: 'GSMArena', url: 'https://www.gsmarena.com/moto_edge_60.php', domain: 'gsmarena.com' }],
    }),
    fetchHttp: async (u) => ({ ok: true, url: u, title: 'GSMArena', markdown: 'Battery 5500mAh '.repeat(15), links: [], source: 'http_fallback' }),
    fetchSnapshot: async (u) => ({ ok: true, url: u, title: 'GSMArena', markdown: 'Battery 5500mAh', links: [], screenshot_base64: 'abc', source: 'steel' }),
    callSynthesis: async () => ({ text: 'Moto Edge 60 offers clean software and strong battery life.' }),
  });
  assert.ok(stepTexts.length >= 4);
  for (const s of stepTexts) {
    assert.equal(bannedRe.test(s), false, `Found banned jargon in step text: "${s}"`);
  }
  assert.ok(stepTexts.includes('Thinking'));
  assert.ok(stepTexts.includes('Searching the web'));
  assert.ok(stepTexts.includes('Reading gsmarena.com'));
  assert.ok(stepTexts.includes('Double-checking details'));
  assert.ok(stepTexts.includes('Writing response'));

  // Aborting via AbortController prevents quota deduction and stops emission.
  const ctrl = new AbortController();
  let chargedOnAbort = 0;
  const abortedEvents = [];
  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'Long task' }],
    taskMode: 'deep',
    signal: ctrl.signal,
    emit: (type, data) => abortedEvents.push({ type, data }),
    onChargeQuota: async () => {
      chargedOnAbort += 1;
      return true;
    },
    callLlm: async () => {
      ctrl.abort();
      return { parsed: { mode: 'research', queries: ['q1'], checklist: ['c1'] } };
    },
    searchWeb: async () => {
      throw new Error('Should not run search after abort');
    },
  });
  assert.equal(chargedOnAbort, 0);
  assert.equal(abortedEvents.some((e) => e.type === 'done'), false);
});

test('buildStreamPromptContext budgets latest page more generously and normalizeDeskStreamDecision enforces forceChat', () => {
  const ctx = buildStreamPromptContext({
    messages: [{ role: 'user', content: 'Compare phones' }],
    visitedPages: [
      { url: 'https://a.example.com', title: 'Page A', markdown: 'A'.repeat(6000), links: [] },
      { url: 'https://b.example.com', title: 'Page B', markdown: 'B'.repeat(12000), links: [] },
    ],
  });
  assert.ok(ctx.includes('VISITED_URLS'));
  assert.ok(ctx.includes('Page B'));
  const forced = normalizeDeskStreamDecision(
    { mode: 'browse', url: 'https://c.example.com', reply_markdown: 'Summary' },
    { visitedPages: [{ url: 'https://a.example.com', title: 'A' }], forceChat: true },
  );
  assert.equal(forced.mode, 'chat');
  assert.equal(forced.sources.length, 1);
});

test('buildViewerUrls derives view_only_url and interactive_url with white-label query params', () => {
  const urls = buildViewerUrls('https://app.steel.dev/v1/sessions/sess_123/debug?token=abc123');
  const viewOnly = new URL(urls.viewOnlyUrl);
  const interactive = new URL(urls.interactiveUrl);
  assert.equal(viewOnly.searchParams.get('interactive'), 'false');
  assert.equal(viewOnly.searchParams.get('hideOverlay'), 'true');
  assert.equal(viewOnly.searchParams.get('hideInteractionDialog'), 'true');
  assert.equal(viewOnly.searchParams.get('token'), 'abc123');
  assert.equal(interactive.searchParams.get('interactive'), null);
  assert.equal(interactive.searchParams.get('hideOverlay'), 'true');
  assert.equal(interactive.searchParams.get('hideInteractionDialog'), 'true');
  assert.equal(interactive.searchParams.get('token'), 'abc123');
});

test('live session control pauses, resumes, enforces ownership, and releases cleanly', async () => {
  const sid = 'sess_ctrl_test_1';
  registerLiveSession(sid, { ownerUserId: 'user_a' });

  // Wrong owner is rejected
  const denied = await pauseLiveSession(sid, { ownerUserId: 'user_b' });
  assert.equal(denied.ok, false);
  assert.equal(denied.status, 403);

  // Correct owner pauses and resumes cleanly
  assert.equal((await pauseLiveSession(sid, { ownerUserId: 'user_a' })).ok, true);
  const waitPromise = waitWhileSessionPaused(sid, { maxWaitMs: 2000 });
  setTimeout(() => { resumeLiveSession(sid, { ownerUserId: 'user_a' }); }, 25);
  const waited = await waitPromise;
  assert.equal(waited.paused, true);
  assert.equal(waited.resumed, true);
  assert.equal(waited.released, false);

  // Release terminates waiter immediately
  assert.equal((await pauseLiveSession(sid, { ownerUserId: 'user_a' })).ok, true);
  const waitRel = waitWhileSessionPaused(sid, { maxWaitMs: 2000 });
  setTimeout(() => { releaseLiveSession(sid, { ownerUserId: 'user_a', env: {} }); }, 20);
  const waitedRel = await waitRel;
  assert.equal(waitedRel.released, true);
  unregisterLiveSession(sid);
});

test('detectBotChallenge detects Cloudflare interstitials and ignores normal pages', () => {
  assert.equal(detectBotChallenge({ url: 'https://robu.in', title: 'Just a moment...', markdown: 'Checking your browser' }).isChallenge, true);
  assert.equal(detectBotChallenge({ url: 'https://example.com', title: 'Attention Required! | Cloudflare', markdown: 'Access denied' }).isChallenge, true);
  assert.equal(detectBotChallenge({ url: 'https://challenges.cloudflare.com/turnstile', title: 'Verify' }).isChallenge, true);
  assert.equal(detectBotChallenge({ url: 'https://sparksin.vercel.app', title: 'Sparks In', markdown: 'Full product pricing table and details.' }).isChallenge, false);
});

test('runDeskChatStreamLoop handles Cloudflare challenge: emits challenge_detected, pivots on timeout, and continues in place on takeover', async () => {
  // Case A: User does NOT take control within 12s window -> pivots cleanly
  const eventsA = [];
  let snapCountA = 0;
  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'check https://blocked.example.com' }],
    seedUrl: 'https://blocked.example.com',
    taskMode: 'quick',
    challengeAutoWaitMs: 1,
    challengeTakeoverWindowMs: 50,
    sleepFn: async () => {},
    emit: (type, data) => eventsA.push({ type, data }),
    createLiveSession: async () => ({
      ok: true,
      session_id: 'sess_ch_a',
      view_only_url: 'https://steel.example/d?interactive=false&hideOverlay=true&hideInteractionDialog=true',
      interactive_url: 'https://steel.example/d?hideOverlay=true&hideInteractionDialog=true',
    }),
    releaseLiveSessionFn: async () => ({ ok: true }),
    sendCommands: async () => ({ ok: true, results: [] }),
    captureLiveSnapshot: async (sid, opts) => {
      if (opts?.fallbackUrl === 'https://alt.example.com') {
        return {
          ok: true,
          url: 'https://alt.example.com',
          title: 'Alternative Source',
          markdown: 'Clean product data from alternative site.',
          snapshotText: '',
          links: [],
          maxScroll: 0,
          source: 'steel',
        };
      }
      snapCountA += 1;
      return {
        ok: true,
        url: 'https://blocked.example.com',
        title: 'Just a moment...',
        markdown: 'Verify you are human',
        snapshotText: 'cf-turnstile',
        links: [],
        maxScroll: 0,
        source: 'steel',
      };
    },
    waitForChallengeWindow: async () => ({ userTookControl: false, resumed: false, released: false, timedOut: true, aborted: false }),
    captureSessionScreenshot: async () => '',
    callLlm: async () => ({ parsed: { mode: 'research', queries: ['alt source'] } }),
    callSynthesis: async () => ({ text: 'Alternative result [1].' }),
    searchWeb: async () => ({ provider: 'mock', summary: 'Alt summary', sources: [{ title: 'Alt', url: 'https://alt.example.com' }] }),
    fetchHttp: async () => ({ ok: true, url: 'https://alt.example.com', title: 'Alt', markdown: 'A'.repeat(250), links: [], source: 'http' }),
  });
  assert.equal(eventsA.some((e) => e.type === 'challenge_detected' && e.data.session_id === 'sess_ch_a'), true);
  assert.equal(snapCountA, 2); // initial + 1 retry after 3s wait
  assert.equal(eventsA.some((e) => e.type === 'done' && !e.data.error), true);

  // Case B: User takes control, solves challenge, taps Done, resume Desk -> continues in place with HUMAN_HANDOFF_COMPLETE note
  const eventsB = [];
  let synthPromptB = '';
  let navCountB = 0;
  let snapCountB = 0;
  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'check https://robu.in/product/esp32' }],
    seedUrl: 'https://robu.in/product/esp32',
    taskMode: 'quick',
    challengeAutoWaitMs: 1,
    challengeTakeoverWindowMs: 50,
    sleepFn: async () => {},
    emit: (type, data) => eventsB.push({ type, data }),
    createLiveSession: async () => ({
      ok: true,
      session_id: 'sess_ch_b',
      view_only_url: 'https://steel.example/d?interactive=false&hideOverlay=true&hideInteractionDialog=true',
      interactive_url: 'https://steel.example/d?hideOverlay=true&hideInteractionDialog=true',
    }),
    releaseLiveSessionFn: async () => ({ ok: true }),
    sendCommands: async (sid, cmds) => {
      if (cmds.some((c) => c.command === 'navigate')) navCountB += 1;
      return { ok: true, results: [] };
    },
    captureLiveSnapshot: async () => {
      snapCountB += 1;
      if (snapCountB <= 2) {
        return {
          ok: true,
          url: 'https://robu.in/product/esp32',
          title: 'Just a moment...',
          markdown: 'Checking your browser',
          snapshotText: 'turnstile',
          links: [],
          maxScroll: 0,
          source: 'steel',
        };
      }
      return {
        ok: true,
        url: 'https://robu.in/cart',
        title: 'Robu Cart',
        markdown: 'ESP32 DevKit added to cart at Rs 399.',
        snapshotText: '',
        links: [],
        maxScroll: 0,
        source: 'steel',
      };
    },
    waitForChallengeWindow: async () => ({ userTookControl: true, resumed: true, released: false, timedOut: false, aborted: false }),
    captureSessionScreenshot: async () => 'IMG',
    callLlm: async () => ({ parsed: { mode: 'chat' } }),
    callSynthesis: async ({ userPrompt }) => {
      synthPromptB = userPrompt;
      return { text: 'ESP32 is in your Robu cart at Rs 399 [1].' };
    },
    searchWeb: async () => ({ provider: 'mock', summary: '', sources: [] }),
    fetchHttp: async () => ({ ok: false }),
  });
  assert.equal(navCountB, 1); // NEVER re-navigated back to start URL after resume!
  assert.ok(synthPromptB.includes('HUMAN_HANDOFF_COMPLETE'));
  assert.ok(synthPromptB.includes('https://robu.in/cart'));
  assert.equal(eventsB.some((e) => e.type === 'step' && e.data.status_text.includes('Continuing from robu.in')), true);
});

test('pickInteractiveExploreTarget and highlight pulse script behave cleanly', () => {
  const snap = [
    '- link "Sign In" [ref=e1]',
    '- button "Accept cookies" [ref=e2]',
    '- link "Pricing" [ref=e3]',
  ].join('\n');
  assert.deepEqual(pickInteractiveExploreTarget(snap), { ref: 'e3', label: 'Pricing' });
  const script = buildHighlightPulseScript({ label: 'Pricing' });
  assert.ok(script.includes('450ms'));
  assert.ok(script.includes('217,107,67'));
});

test('runDeskChatStreamLoop streams live_session, drives Commands API, captures final frame, and always releases session', async () => {
  const events = [];
  const commandsSent = [];
  let releasedId = '';
  let screenshotCaptured = false;

  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'open sparksin.vercel.app and summarize it' }],
    seedUrl: 'https://sparksin.vercel.app',
    taskMode: 'quick',
    emit: (type, data) => events.push({ type, data }),
    createLiveSession: async () => ({
      ok: true,
      session_id: 'sess_live_42',
      view_only_url: 'https://steel.example/debug?token=t&interactive=false',
      interactive_url: 'https://steel.example/debug?token=t',
    }),
    releaseLiveSessionFn: async (sid) => {
      releasedId = sid;
      return { ok: true };
    },
    sendCommands: async (sid, cmds) => {
      commandsSent.push(...cmds);
      return { ok: true, status: 200, results: [] };
    },
    captureLiveSnapshot: async () => ({
      ok: true,
      needs_user_browser: false,
      url: 'https://sparksin.vercel.app',
      title: 'Sparks In',
      markdown: 'Sparks In is a live product page with pricing and specs.',
      links: [],
      snapshotText: '- link "Pricing" [ref=e5]',
      maxScroll: 900,
      source: 'steel',
    }),
    highlightAndAct: async (sid, act) => {
      commandsSent.push({ command: 'highlight_and_act', ...act });
      return { ok: true, results: [] };
    },
    captureSessionScreenshot: async (sid) => {
      screenshotCaptured = sid === 'sess_live_42';
      return 'FINAL_JPEG_BASE64';
    },
    waitWhilePaused: async () => ({ paused: false, resumed: false, released: false }),
    callLlm: async () => ({ parsed: { mode: 'chat', thread_title: 'Sparks In Summary' } }),
    callSynthesis: async () => ({ text: 'Sparks In overview [1].\n<!--FOLLOW_UPS: ["Check pricing details"]-->' }),
    searchWeb: async () => ({ provider: 'mock', summary: '', sources: [] }),
    fetchHttp: async () => ({ ok: false }),
    fetchSnapshot: async () => ({ ok: false }),
  });

  assert.equal(events.some((e) => e.type === 'live_session' && e.data.session_id === 'sess_live_42'), true);
  assert.equal(commandsSent.some((c) => c.command === 'navigate' && c.url === 'https://sparksin.vercel.app'), true);
  assert.equal(commandsSent.some((c) => c.command === 'scroll'), true);
  assert.equal(commandsSent.some((c) => c.command === 'highlight_and_act' && c.target === 'e5'), true);
  assert.equal(screenshotCaptured, true);
  assert.equal(events.some((e) => e.type === 'frame' && e.data.screenshot_base64 === 'FINAL_JPEG_BASE64'), true);
  assert.equal(releasedId, 'sess_live_42');
  assert.equal(events.some((e) => e.type === 'done' && !e.data.error), true);
});
