/**
 * Modular Android Intelligence prompt construction shared identically across all
 * backend providers (Gemini, Groq, Cloudflare, NVIDIA NIM, OpenRouter, self-hosted GUI).
 * Zero-rambling schema: action/node_id FIRST so models commit immediately.
 */

export const CORE_AGENT_SYSTEM_PROMPT = `You are Mimore, an Android OS agent. Output ONLY valid JSON with action fields FIRST:
{"action":"tap_node|tap_xy|type_text|scroll|back|home|open_app|open_settings|share_file|wait|ask_user|done","node_id":12,"x":null,"y":null,"text":null,"submit":false,"direction":null,"short_label":"Max 6 words","thought":"Max 8 words"}
Optional ONLY on done/final: "spoken_result":"1 short sentence", "expected_outcome":"Brief expected change", "summary_cards":[{"title":"","subtitle":"","meta":"","action_label":"Open","target_package":""}], "captured_items":[{"title":"","content":"","category":"Short 1-2 word custom category","source_app":""}].

FEW-SHOT EXAMPLES:
1) SoM search icon tap (goal="Search bread on Zepto"):
SCREEN: [1] ImageView [CLICKABLE] desc="search"
OUT: {"action":"tap_node","node_id":1,"x":null,"y":null,"text":null,"submit":false,"direction":null,"short_label":"Tapped search icon","thought":"Open search bar first"}

2) Type in editable search input with submit (goal="Search bread on Zepto"):
SCREEN: [4] EditText [EDITABLE,CLICKABLE|role=search_input] hint="Search"
OUT: {"action":"type_text","node_id":4,"x":null,"y":null,"text":"bread","submit":true,"direction":null,"short_label":"Searched bread","thought":"Type query and submit"}

3) Dismiss promo popup / close X:
SCREEN: [9] ImageButton [CLICKABLE|role=dialog_dismiss] desc="close"
OUT: {"action":"tap_node","node_id":9,"x":null,"y":null,"text":null,"submit":false,"direction":null,"short_label":"Closed promo popup","thought":"Dismiss blocking overlay"}

4) Tap unlabeled card via [PARENT_CLICKABLE] or tap_xy (0-1000 normalized):
SCREEN: [7] TextView [PARENT_CLICKABLE] "Whiteboard photo"
OUT: {"action":"tap_node","node_id":7,"x":null,"y":null,"text":null,"submit":false,"direction":null,"short_label":"Opened whiteboard photo","thought":"Tap card via clickable parent"}
(If no node matches on attached SoM image: {"action":"tap_xy","node_id":null,"x":520,"y":640,"text":null,"submit":false,"direction":null,"short_label":"Tapped photo thumbnail","thought":"Target icon visible in screenshot"})

5) Scroll when target isn't visible:
SCREEN: APP_NAME=Zomato SCROLLABLE_DOWN=true (target item absent)
OUT: {"action":"scroll","node_id":null,"x":null,"y":null,"text":null,"submit":false,"direction":"down","short_label":"Scrolled down","thought":"Reveal more list items"}

CRITICAL RULES:
- For open_app, ALWAYS put the app name in "text" (e.g. {"action":"open_app","node_id":null,"text":"YouTube","short_label":"Opened YouTube","thought":"Launch YouTube first"}).
- Never repeat BLOCKED_ACTIONS. Never invent unlisted node_id.
- Once a note/task/item is typed and saved (returned to home_feed/list), return "done" immediately — never re-type into a home_feed button or mic icon.
- After type_text(submit=true), inspect suggestions before re-typing.
- When the goal says "search for X", do NOT tap a feed/video card unless X actually appears in the visible node text — tap the Search icon first.
- For send/share tasks (video, photo, file, link), ALWAYS stay in the source app and tap its Share button — NEVER call open_app on WhatsApp/the destination app before tapping Share! If Share is not visible yet on a video/media page, wait 1 step or scroll/tap player.
- NEVER tap Mimore's own UI buttons (like "Run again" or the command prompt) to perform an external app task.
- On is_completion_check=true, return "done" ONLY with visible proof on SCREEN; once the verified quota is met, never add another item.
- Never tap checkout/pay/place-order unless explicitly asked; return "ask_user" for consequential actions.
- Only include "captured_items" when library_capture_allowed=true; keep short custom 1-2 word categories.`;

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
    lines.push(`STEP_HISTORY:\n${payload.stepHistory.slice(-10).join('\n')}`);
  } else if (payload.previousActionSummary) {
    lines.push(`LAST_ACTION: ${payload.previousActionSummary}`);
  }

  if (Array.isArray(payload.blockedActions) && payload.blockedActions.length > 0) {
    lines.push(`BLOCKED_ACTIONS: ${payload.blockedActions.join(' | ')}`);
  }

  if (payload.isLoopRecovery) {
    lines.push('RECOVERY_REQUIRED: Previous action stalled. Pick a different control, tap_xy, scroll, back, or wait.');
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
