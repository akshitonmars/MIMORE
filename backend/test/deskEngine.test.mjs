import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildStreamPromptContext,
  detectHumanHandoff,
  normalizeDeskAction,
  normalizeDeskChatResponse,
  normalizeDeskStreamDecision,
  normalizeWatchEvaluation,
  runDeskChatStreamLoop,
} from '../api/v1/_lib/deskEngine.js';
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

test('runDeskChatStreamLoop intercepts search engine browse URLs into fast search API and exposes UTC usage timestamps', async () => {
  const events = [];
  let searchCalls = 0;
  let cfCalls = 0;
  let round = 0;

  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'Moto Edge 60 vs Redmi Note 14 Pro?' }],
    emit: (type, data) => events.push({ type, data }),
    searchWeb: async (q) => {
      searchCalls += 1;
      return {
        provider: 'gemini_grounding',
        summary: `Quick comparison for ${q}: Moto Edge 60 is lighter; Redmi has a bigger battery.`,
        sources: [{ title: 'GSMArena', url: 'https://www.gsmarena.com/compare', domain: 'gsmarena.com', snippet: 'Specs' }],
      };
    },
    fetchSnapshot: async () => {
      cfCalls += 1;
      return { ok: false, error: 'Should not scrape DDG' };
    },
    callLlm: async () => {
      round += 1;
      if (round === 1) {
        return {
          parsed: {
            mode: 'browse',
            url: 'https://html.duckduckgo.com/html/?q=moto+edge+60+vs+redmi+note+14+pro',
            status_text: 'Searching specs…',
          },
        };
      }
      return {
        parsed: {
          mode: 'chat',
          reply_markdown: 'Both are strong mid-rangers.',
          sources: [{ title: 'GSMArena', url: 'https://www.gsmarena.com/compare' }],
        },
      };
    },
    onChargeQuota: async () => true,
  });

  assert.equal(searchCalls, 1);
  assert.equal(cfCalls, 0);
  assert.equal(events[events.length - 1].data.sources.length, 1);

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

test('runDeskChatStreamLoop streams step, tab_update, frame, done and charges quota once', async () => {
  const events = [];
  let chargeCount = 0;
  let llmRound = 0;

  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'Price of Moto Edge 60?' }],
    emit: (type, data) => events.push({ type, data }),
    onChargeQuota: async () => {
      chargeCount += 1;
      return true;
    },
    fetchSnapshot: async (url) => ({
      ok: true,
      needs_user_browser: false,
      url,
      title: 'Moto Edge 60 — Store',
      screenshot_base64: 'ZmFrZV9qcGVn',
      markdown: '# Moto Edge 60\nPrice: ₹24,999',
      links: [{ title: 'Specs', url: 'https://shop.example.com/specs' }],
    }),
    callLlm: async () => {
      llmRound += 1;
      if (llmRound === 1) {
        return {
          parsed: {
            mode: 'browse',
            status_text: 'Checking Moto Edge 60 price…',
            url: 'https://shop.example.com/moto-edge-60',
          },
        };
      }
      return {
        parsed: {
          mode: 'chat',
          reply_markdown: 'The **Moto Edge 60** is listed at **₹24,999**.',
          sources: [{ title: 'Store', url: 'https://shop.example.com/moto-edge-60' }],
        },
      };
    },
  });

  assert.equal(chargeCount, 1);
  const types = events.map((e) => e.type);
  assert.ok(types.includes('step'));
  assert.ok(types.includes('tab_update'));
  assert.ok(types.includes('frame'));
  assert.equal(types[types.length - 1], 'done');
  const done = events[events.length - 1].data;
  assert.equal(done.quota_charged, true);
  assert.ok(done.reply_markdown.includes('₹24,999'));
  assert.equal(done.sources.length, 1);
});

test('runDeskChatStreamLoop emits handoff and skips quota on login/CAPTCHA block', async () => {
  const events = [];
  let chargeCount = 0;

  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'Open my bank statement' }],
    emit: (type, data) => events.push({ type, data }),
    onChargeQuota: async () => {
      chargeCount += 1;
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
    callLlm: async () => ({
      parsed: {
        mode: 'browse',
        status_text: 'Opening portal…',
        url: 'https://portal.example.com/login',
      },
    }),
  });

  assert.equal(chargeCount, 0);
  const types = events.map((e) => e.type);
  assert.ok(types.includes('handoff'));
  assert.equal(events.find((e) => e.type === 'handoff').data.url, 'https://portal.example.com/login');
  assert.equal(events[events.length - 1].data.quota_charged, false);
});

test('runDeskChatStreamLoop answers direct chat without calling Cloudflare and skips quota on browse failure', async () => {
  const chatEvents = [];
  let cfCalls = 0;
  let chatCharge = 0;
  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'What is 15% of 200?' }],
    emit: (type, data) => chatEvents.push({ type, data }),
    onChargeQuota: async () => {
      chatCharge += 1;
      return true;
    },
    fetchSnapshot: async () => {
      cfCalls += 1;
      return { ok: false, error: 'Should not be called' };
    },
    callLlm: async () => ({
      parsed: { mode: 'chat', reply_markdown: '15% of 200 is **30**.', sources: [] },
    }),
  });
  assert.equal(cfCalls, 0);
  assert.equal(chatCharge, 1);
  assert.equal(chatEvents[chatEvents.length - 1].data.reply_markdown, '15% of 200 is **30**.');

  const errEvents = [];
  let errCharge = 0;
  await runDeskChatStreamLoop({
    messages: [{ role: 'user', content: 'Check flaky.example.com' }],
    emit: (type, data) => errEvents.push({ type, data }),
    onChargeQuota: async () => {
      errCharge += 1;
      return true;
    },
    fetchSnapshot: async () => ({ ok: false, needs_user_browser: false, error: 'Timeout loading page.' }),
    callLlm: async () => ({
      parsed: { mode: 'browse', status_text: 'Opening flaky site…', url: 'https://flaky.example.com/' },
    }),
  });
  assert.equal(errCharge, 0);
  assert.equal(errEvents[errEvents.length - 1].data.error, true);
  assert.equal(errEvents[errEvents.length - 1].data.quota_charged, false);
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
