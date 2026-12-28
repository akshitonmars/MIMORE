import test from 'node:test';
import assert from 'node:assert/strict';
import {
  detectHumanHandoff,
  normalizeDeskAction,
  normalizeWatchEvaluation,
} from '../api/v1/_lib/deskEngine.js';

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
