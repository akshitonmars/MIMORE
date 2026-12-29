/**
 * Modular Android Intelligence prompt construction shared identically across all
 * backend providers (Gemini, Groq, Cloudflare, NVIDIA NIM, OpenRouter, self-hosted GUI).
 * Ultra-lean static prefix for automatic prompt caching; "thought" first in JSON schema.
 */

export const CORE_AGENT_SYSTEM_PROMPT = `You are Mimore, an Android OS agent. Output ONLY valid JSON:
{"thought":"max 12 words","action":"tap_node|tap_xy|type_text|scroll|back|home|open_app|deep_link|open_settings|share_file|wait|ask_user|done","node_id":null,"app_name":null,"uri":null,"text":null,"submit":false,"direction":null,"x":null,"y":null,"short_label":"max 6 words"}
Optional on done ONLY: "spoken_result":"1 sentence","expected_outcome":"brief change","summary_cards":[{"title":"","subtitle":"","meta":"","action_label":"Open","target_package":""}],"captured_items":[{"title":"","content":"","category":"1-2 words","source_app":""}]
Rules:
1. SHARE-BEFORE-SWITCH: Never call open_app for destination app (WhatsApp/Telegram) until Share was tapped or link copied in source app.
2. SEARCH-BEFORE-TAP: When goal says "search for X", NEVER tap a feed/video card unless X visibly appears in node text; open Search first.
3. AUTO-SAVE: Notes/Settings apps (e.g. Google Keep) auto-save; once typed and verified, return done — never tap + or mic to "save".
4. DEEP-LINK-FIRST: If a matching route appears in discovered_deep_links, use deep_link with its uri instead of tapping menus.
5. SHOPPING-ADD: On shopping apps, tap ADD (...) directly; if a product details page opens for the wrong item, press back instead of scrolling into 'Similar products'.
6. MESSAGING-ROW: On messaging apps, tap the chat row—never [AVATAR]. If a profile popup or Group icon viewer opens, tap Message contact or press back.
7. SEARCH-ONLY-DONE: If goal only asks to search/find X (no add/buy/order/play/click/open/cart/cheapest verb) and SCREEN shows nav=search_results with matching results, return done immediately.
8. YOUTUBE-AD: On nav=video_ad, if skip_ad_button ("Skip ad") is visible, tap its exact #node_id; otherwise wait 3s. NEVER tap "Visit advertiser" (player_learn_more_button) or blind top coordinates.
9. YOUTUBE-PLAYING: On nav=video_player, if the visible video title matches the user's play/watch YouTube goal and playback is active ("Pause video" or elapsed playback time present), return done immediately.
For open_app set app_name/text. For tap_xy use 0-1000 normalized x,y. Never repeat BLOCKED_ACTIONS or invent unlisted node_id. Never tap checkout/pay/place-order/send without ask_user.`;

export const MODULAR_PLAN_SYSTEM_PROMPT = `You are Mimore, a fast native Android voice assistant performing intent triage.
Output strict JSON:
{
  "execution_tier": "TIER_A_LOCKSCREEN_SAFE | TIER_B_REQUIRES_UNLOCK",
  "target_app": "optional app name or package if Tier B (e.g. Gallery, Files, Zepto, Zomato, WhatsApp, Maps)",
  "spoken_ack": "Short persona-matched acknowledgment (empty string in quiet_mode)",
  "spoken_result": "Natural spoken answer ONLY when execution_tier is TIER_A_LOCKSCREEN_SAFE and no app UI automation is needed; otherwise empty string"
}
Rules:
1. SOURCE_APP_FIRST: For send/share tasks (photo, video, PDF, link), ALWAYS open the source app first (Gallery, Files, Browser). Reach the destination app via the Share button — never open the destination app first.
2. TIER_A_LOCKSCREEN_SAFE: general Q&A, follow-ups, calculations, summarizing Memory/Library/notifications, alarms/timers, or direct RemoteInput replies.
3. TIER_B_REQUIRES_UNLOCK: opening or navigating Android apps, files, Settings UI, or multi-step workflows.
4. Use RETRIEVED_MEMORY and APP_KNOWLEDGE when provided.
5. If is_device_locked=true AND TIER_B_REQUIRES_UNLOCK, set spoken_ack to a gentle unlock prompt.
6. Sound natural and concise without markdown, URLs, or emojis. Respect voice_persona: sharp_brief (<=12 words), warm_friend (concise & natural), quiet_mode ("").`;

export function buildModularStepUserPrompt(payload, personaDirective) {
  const lines = [];
  lines.push(`GOAL: ${payload.goal}`);
  const fgPkg = payload.deviceContext?.foreground_package || payload.current_package || '';
  if (fgPkg) lines.push(`CURRENT_PACKAGE: ${fgPkg}`);
  lines.push(`STEP: ${payload.step}/${payload.maxSteps}`);
  if (payload.perception_mode) {
    lines.push(`PERCEPTION_MODE: ${payload.perception_mode}`);
  }
  const taskState = payload.task_state || payload.taskState || '';
  if (taskState) lines.push(`TASK_STATE (durable; preserve across steps):\n${String(taskState).slice(0, 1600)}`);
  if (payload.is_completion_check === true) {
    lines.push(
      'COMPLETION_CHECK: Verify completion only if visible evidence clearly proves the result on SCREEN. Return "done" only if proven; else next concrete action or "ask_user".',
    );
  }
  lines.push(personaDirective);

  const intel = payload.intelligence_context || payload.intelligenceContext || null;
  if (intel && typeof intel === 'object') {
    if (intel.device_profile) lines.push(`DEVICE_PROFILE: ${intel.device_profile}`);
    if (intel.screen_understanding) lines.push(`SCREEN_UNDERSTANDING: ${intel.screen_understanding}`);
    if (Array.isArray(intel.android_hints) && intel.android_hints.length > 0) {
      lines.push(`ANDROID_INTELLIGENCE:\n- ${intel.android_hints.slice(0, 3).join('\n- ')}`);
    }
    if (intel.app_knowledge) lines.push(`APP_KNOWLEDGE: ${intel.app_knowledge}`);
    if (Array.isArray(intel.retrieved_memories) && intel.retrieved_memories.length > 0) {
      const memLines = intel.retrieved_memories.slice(0, 5).map((m) => {
        const conf = typeof m.confidence === 'number' ? m.confidence.toFixed(2) : '0.80';
        return `[${m.category}|c=${conf}] ${m.title}: ${m.content}`;
      });
      lines.push(`RETRIEVED_MEMORY:\n- ${memLines.join('\n- ')}`);
    }
    if (intel.temporary_plan) lines.push(`TEMPORARY_PLAN: ${intel.temporary_plan}`);
  }

  if (payload.deviceContext) {
    const dc = { ...payload.deviceContext };
    const includeApps = Number(payload.step) <= 1 || Boolean(payload.isLoopRecovery);
    if (includeApps && Array.isArray(dc.installed_apps)) {
      dc.installed_apps = dc.installed_apps.slice(0, 15).map((a) => `${a.name}:${a.packageName}`);
    } else {
      delete dc.installed_apps;
    }
    lines.push(`DEVICE_CONTEXT: ${JSON.stringify(dc)}`);
  }

  if (Array.isArray(payload.stepHistory) && payload.stepHistory.length > 0) {
    lines.push(`RECENT_ACTIONS:\n${payload.stepHistory.slice(-10).join('\n')}`);
  } else if (payload.previousActionSummary) {
    lines.push(`RECENT_ACTIONS: ${payload.previousActionSummary}`);
  }

  if (Array.isArray(payload.blockedActions) && payload.blockedActions.length > 0) {
    lines.push(`BLOCKED_ACTIONS: ${payload.blockedActions.join(' | ')}`);
  }

  if (payload.isLoopRecovery) {
    lines.push('RECOVERY_REQUIRED: Previous action stalled. Pick a different control, tap_xy, scroll, back, or wait.');
  }

  const deepLinks = payload.discovered_deep_links || payload.discoveredDeepLinks || [];
  if (Array.isArray(deepLinks) && deepLinks.length > 0) {
    lines.push(`DISCOVERED_DEEP_LINKS:\n- ${deepLinks.slice(0, 10).join('\n- ')}`);
  }

  lines.push(`SCREEN:\n${payload.prunedScreenText}`);
  return lines.join('\n');
}

export function buildModularPlanUserPrompt(payload, personaDirective) {
  const lines = [
    `GOAL: ${payload.goal}`,
    personaDirective,
  ];
  const intel = payload.intelligence_context || payload.intelligenceContext || null;
  if (intel && typeof intel === 'object') {
    if (intel.app_knowledge) lines.push(`APP_KNOWLEDGE: ${intel.app_knowledge}`);
    if (Array.isArray(intel.retrieved_memories) && intel.retrieved_memories.length > 0) {
      const memLines = intel.retrieved_memories.slice(0, 4).map((m) => `[${m.category}] ${m.title}: ${m.content}`);
      lines.push(`RETRIEVED_MEMORY: ${memLines.join(' | ')}`);
    }
  }
  if (Array.isArray(payload.conversation_history) && payload.conversation_history.length > 0) {
    const recentTurns = payload.conversation_history
      .slice(-8)
      .map((t) => `${String(t.role || 'user').toUpperCase()}: ${String(t.text || '').trim()}`)
      .filter((l) => l.length > 6);
    if (recentTurns.length > 0) {
      lines.push(`RECENT_CONVERSATION:\n${recentTurns.join('\n')}`);
    }
  }
  if (Array.isArray(payload.library_hints) && payload.library_hints.length > 0) {
    lines.push(`LIBRARY_HINTS: ${JSON.stringify(payload.library_hints.slice(0, 6))}`);
  }
  if (payload.deviceContext) {
    lines.push(`DEVICE_CONTEXT: ${JSON.stringify(payload.deviceContext)}`);
  }
  return lines.join('\n');
}
