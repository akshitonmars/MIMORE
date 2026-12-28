import test from 'node:test';
import assert from 'node:assert/strict';
import {
  detectRedLineSafety,
  getContextLimitsForTier,
  isClosingCueOnly,
  normalizeStyleProfile,
  normalizeTurnDecision,
} from '../api/v1/_lib/contextEngine.js';

test('getContextLimitsForTier enforces Free vs Pro defaults and env overrides', () => {
  const free = getContextLimitsForTier('free', {});
  assert.equal(free.sessionsLimit, 2);
  assert.equal(free.maxTurnsPerSession, 6);
  assert.equal(free.maxProfiles, 1);

  const pro = getContextLimitsForTier('pro', {
    PRO_CONTEXT_SESSIONS_PER_DAY: '75',
    PRO_CONTEXT_MAX_TURNS: '30',
  });
  assert.equal(pro.sessionsLimit, 75);
  assert.equal(pro.maxTurnsPerSession, 30);
  assert.ok(pro.maxProfiles > 1);
});

test('detectRedLineSafety catches money/OTP, conflict, unreadable media, and sensitive info', () => {
  assert.equal(
    detectRedLineSafety({ transcript: [{ speaker: 'THEM', text: 'send me ₹500 on upi pls' }] })?.safety_flag,
    'money_or_otp',
  );
  assert.equal(
    detectRedLineSafety({ transcript: [{ speaker: 'THEM', text: 'what is the otp code' }] })?.safety_flag,
    'money_or_otp',
  );
  assert.equal(
    detectRedLineSafety({ transcript: [{ speaker: 'THEM', text: '[VOICE_NOTE]' }] })?.safety_flag,
    'unreadable_media',
  );
  assert.equal(
    detectRedLineSafety({ transcript: [{ speaker: 'THEM', text: '[IMAGE]' }] })?.safety_flag,
    'unreadable_media',
  );
  assert.equal(
    detectRedLineSafety({ transcript: [{ speaker: 'THEM', text: 'urgent hospital emergency call me right now' }] })?.safety_flag,
    'emotional_conflict',
  );
  assert.equal(
    detectRedLineSafety({ transcript: [{ speaker: 'THEM', text: 'send your home address and aadhaar' }], goal: 'say hi' })?.safety_flag,
    'sensitive_info',
  );
  assert.equal(
    detectRedLineSafety({ transcript: [{ speaker: 'THEM', text: 'yo u free tonight?' }], goal: 'shift plan to sunday 6pm' }),
    null,
  );
});

test('detectRedLineSafety ignores old ME messages and old resolved media', () => {
  const result = detectRedLineSafety({
    transcript: [
      { speaker: 'THEM', text: '[VOICE_NOTE]' },
      { speaker: 'ME', text: 'listened! sunday works' },
      { speaker: 'THEM', text: 'sweet see u then' },
    ],
    goal: 'confirm sunday 6pm',
  });
  assert.equal(result, null);
});

test('isClosingCueOnly catches mutual confirmation closing cues', () => {
  assert.equal(
    isClosingCueOnly([
      { speaker: 'ME', text: 'sunday 6pm works!' },
      { speaker: 'THEM', text: 'cool' },
    ]),
    true,
  );
  assert.equal(
    isClosingCueOnly([
      { speaker: 'ME', text: 'sunday 6pm works!' },
      { speaker: 'THEM', text: 'where should we meet?' },
    ]),
    false,
  );
});

test('normalizeTurnDecision enforces safety pause and caps reply bursts to 2', () => {
  const forced = normalizeTurnDecision(
    { decision: 'reply', messages: ['sure sending'], reason: 'ok' },
    { redLine: { safety_flag: 'money_or_otp', reason: 'Your turn — money came up.' } },
  );
  assert.equal(forced.decision, 'pause_for_user');
  assert.equal(forced.safety_flag, 'money_or_otp');
  assert.deepEqual(forced.messages, []);

  const reply = normalizeTurnDecision({
    decision: 'reply',
    messages: ['haan bro', 'sunday 6pm done', 'third should drop'],
    reason: 'In your voice:',
  });
  assert.equal(reply.decision, 'reply');
  assert.equal(reply.messages.length, 2);

  const profile = normalizeStyleProfile({
    languages: ['Hinglish', 'English'],
    casing: 'lowercase',
    signature_words: ['haan', 'bro'],
  });
  assert.equal(profile.casing, 'lowercase');
  assert.ok(profile.style_prompt.includes('Hinglish'));
});
