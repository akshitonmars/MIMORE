export const VERSION_API_URL = 'https://backend-xi-three-47.vercel.app/app/version';
export const GITHUB_RELEASES_URL = 'https://github.com/akshitonmars/MIMORE/releases';
export const GITHUB_REPO_URL = 'https://github.com/akshitonmars/MIMORE';

export const FALLBACK_RELEASE = {
  versionName: '0.10.9',
  versionCode: 76,
  apkUrl: 'https://github.com/akshitonmars/MIMORE/releases/download/v0.10.9%2B76/app-release.apk',
  releaseUrl: 'https://github.com/akshitonmars/MIMORE/releases/tag/v0.10.9%2B76',
  apkSizeLabel: '121 MB',
  sha256: '06245a8cb0b7226c8aef09fb0cdff7991603b40a50f0e52d6296db4b806632a5',
  certSha256: '952662db54ff432a36954005b47f42ad69c8dd5827104c293958293b1bdf8672',
  releaseNotes: [],
  minAndroid: 'Android 11+ (API 30)',
  packageName: 'com.mimore.app',
};

export const ECOSYSTEM_APPS = [
  { name: 'Blinkit', subtitle: '9-min groceries', logo: '/logos/blinkit.png' },
  { name: 'Zepto', subtitle: '10-min delivery', logo: '/logos/zepto.png' },
  { name: 'Zomato', subtitle: 'Food & dining', logo: '/logos/zomato.png' },
  { name: 'Swiggy', subtitle: 'Order food', logo: '/logos/swiggy.png' },
  { name: 'WhatsApp', subtitle: 'Chats & replies', logo: '/logos/whatsapp.png' },
  { name: 'YouTube', subtitle: 'Search & play', logo: '/logos/youtube.png' },
  { name: 'Google Maps', subtitle: 'Live navigation', logo: '/logos/maps.png' },
  { name: 'Spotify', subtitle: 'Music & playlists', logo: '/logos/spotify.png' },
  { name: 'Gmail', subtitle: 'Draft & send', logo: '/logos/gmail.png' },
  { name: 'Play Store', subtitle: 'Find & install', logo: '/logos/playstore.png' },
  { name: 'Instagram', subtitle: 'Messages & feed', logo: '/logos/instagram.svg' },
  { name: 'Telegram', subtitle: 'Chats & files', logo: '/logos/telegram.svg' },
  { name: 'Uber', subtitle: 'Book rides', logo: '/logos/uber.svg' },
];

export const COMMAND_FLOWS = [
  {
    id: 'compare',
    label: 'Compare prices',
    prompt: 'Compare milk prices on Blinkit and Zepto',
    apps: [
      { name: 'Blinkit', logo: '/logos/blinkit.png' },
      { name: 'Zepto', logo: '/logos/zepto.png' },
    ],
    hudStatus: 'Checked both carts',
    resultSummary: 'Opened Blinkit & Zepto, read pack sizes and prices, and kept checkout untouched for you.',
    steps: [
      { idx: '01', app: 'Intent', action: 'Split into two parallel grocery lookups', tag: 'Tier 0' },
      { idx: '02', app: 'Blinkit', action: 'Open search → query “milk 1L” → capture price cards', tag: 'UI Tree' },
      { idx: '03', app: 'Zepto', action: 'Switch app → compare matching 1L pack & delivery fee', tag: 'Verified' },
      { idx: '04', app: 'HUD', action: 'Show concise summary card — payment screen stays locked', tag: 'Safe stop' },
    ],
  },
  {
    id: 'music',
    label: 'Play music',
    prompt: 'Play chill music on YouTube',
    apps: [{ name: 'YouTube', logo: '/logos/youtube.png' }],
    hudStatus: 'Playing on YouTube',
    resultSummary: 'Launched YouTube directly via Android shortcut and started playback with minimal steps.',
    steps: [
      { idx: '01', app: 'Intent', action: 'Route to media shortcut for YouTube', tag: 'Tier 0' },
      { idx: '02', app: 'YouTube', action: 'Tap Search → enter “chill music” → submit IME enter', tag: 'Action' },
      { idx: '03', app: 'YouTube', action: 'Pick top playable mix and confirm playback started', tag: 'Verified' },
      { idx: '04', app: 'HUD', action: 'Collapse ticker pill back into the corner', tag: 'Done' },
    ],
  },
  {
    id: 'maps',
    label: 'Navigate nearby',
    prompt: 'Find coffee shops nearby on Maps',
    apps: [{ name: 'Google Maps', logo: '/logos/maps.png' }],
    hudStatus: 'Showing nearby cafés',
    resultSummary: 'Jumped straight into Google Maps with nearby filter ready so you can tap Start.',
    steps: [
      { idx: '01', app: 'Intent', action: 'Resolve Google Maps package & launch deep link', tag: 'Tier 0' },
      { idx: '02', app: 'Maps', action: 'Populate “coffee shops nearby” search query', tag: 'UI Tree' },
      { idx: '03', app: 'Maps', action: 'Surface top-rated open cafés with live distance', tag: 'Verified' },
      { idx: '04', app: 'HUD', action: 'Pause neatly so you pick your destination', tag: 'Ready' },
    ],
  },
  {
    id: 'share',
    label: 'Share a file',
    prompt: 'Find my latest screenshot and share on WhatsApp',
    apps: [{ name: 'WhatsApp', logo: '/logos/whatsapp.png' }],
    hudStatus: 'Ready to send',
    resultSummary: 'Located the newest local screenshot via File Finder and paused before tapping Send.',
    steps: [
      { idx: '01', app: 'Files', action: 'Query local screenshots folder for newest image', tag: 'Tier 0' },
      { idx: '02', app: 'Android', action: 'Build native share intent for WhatsApp', tag: 'Intent' },
      { idx: '03', app: 'Guard', action: 'Mask sensitive previews & check protected contacts', tag: 'Privacy' },
      { idx: '04', app: 'Confirm', action: 'Hold at Level 3 drawer — you tap Send', tag: 'Confirm' },
    ],
  },
];

export const ARCHITECTURE_STAGES = [
  {
    idx: '01',
    title: 'Direct OS shortcuts first',
    description:
      'Launches apps, jumps to OS Settings, starts timers, finds local files, and shares PDFs deterministically before ever invoking a model.',
    detail: 'IntentExecutor · LocalFileFinder · VIP Watch',
  },
  {
    idx: '02',
    title: 'Pruned screen perception',
    description:
      'Compacts the live accessibility tree into clean indexed controls with screenshot fallback when needed — while redacting OTPs, passwords, cards, and UPI IDs locally.',
    detail: 'UiTreePruner · PiiRedactor · Multimodal failover',
  },
  {
    idx: '03',
    title: 'Floating pill, full control',
    description:
      'A calm pocket-instrument overlay tracks each step in real time, opens a confirmation drawer before sensitive taps, and includes an instant Kill Switch.',
    detail: 'FloatingHudOverlay · Level 3 confirm · Stop anytime',
  },
];

export const PRIVACY_PILLARS = [
  {
    code: 'L4',
    title: 'Financial & security apps hard-blocked',
    body: 'Google Pay, PhonePe, Paytm, BHIM, CRED, banking apps, Bitwarden, 1Password, authenticators, and Android credential screens immediately blind perception and pause the agent.',
  },
  {
    code: 'PII',
    title: 'Local redaction before transit',
    body: 'Passwords, OTP codes, card numbers, CVVs, and UPI IDs are masked on-device before pruned screen context reaches the backend gateway.',
  },
  {
    code: 'L3',
    title: 'Confirmation before sensitive taps',
    body: 'Final actions like sending messages or sharing files wait for your explicit approval inside the floating confirmation drawer.',
  },
  {
    code: 'USR',
    title: 'One-tap data controls',
    body: 'Manage protected apps, toggle notification watching, clear task history or library captures, and delete your voiceprint directly in Privacy.',
  },
];

export const PRO_COMPARISON_METRICS = [
  { label: 'Hourly tasks (rolling 60m)', freeText: '3', proText: '5', freeValue: 3, proValue: 5 },
  { label: 'Daily tasks', freeText: '10', proText: '30', freeValue: 10, proValue: 30 },
  { label: 'Steps per task', freeText: '15', proText: '30', freeValue: 15, proValue: 30 },
  { label: 'Private memory space', freeText: '64 KB (1×)', proText: '512 KB (8×)', freeValue: 64, proValue: 512 },
];

export const PRO_FEATURES = [
  {
    title: 'Priority AI',
    subtitle: 'Faster routing and sharper reasoning on commands.',
  },
  {
    title: 'VIP auto-replies',
    subtitle: 'Instant smart replies and matching for VIP contacts.',
  },
  {
    title: 'Voice & Hinglish',
    subtitle: 'Lower-latency speech across English, Hindi, and Hinglish.',
  },
  {
    title: 'Extended history',
    subtitle: 'Longer cloud-synced logs and early agent capabilities.',
  },
];

export const BRAND_ASSETS = [
  {
    name: 'App Icon (Round)',
    file: 'ic_launcher_round.png',
    src: '/assets/ic_launcher_round.png',
    bg: 'light',
    note: '192×192 · xxxhdpi',
  },
  {
    name: 'App Icon (Adaptive)',
    file: 'ic_launcher.png',
    src: '/assets/ic_launcher.png',
    bg: 'light',
    note: '192×192 · xxxhdpi',
  },
  {
    name: 'Splash Mark',
    file: 'ic_mimore_splash_mark.png',
    src: '/assets/ic_mimore_splash_mark.png',
    bg: 'paper',
    note: '512×512 · Android 12+',
  },
  {
    name: 'Launcher Foreground',
    file: 'ic_launcher_foreground.png',
    src: '/assets/ic_launcher_foreground.png',
    bg: 'paper',
    note: '432×432 · adaptive layer',
  },
  {
    name: 'Brand Tile',
    file: 'mimore-logo.png',
    src: '/assets/mimore-logo.png',
    bg: 'dark',
    note: '512×512 · email & web',
  },
  {
    name: 'Tintable Mark',
    file: 'ic_mimore_mark.png',
    src: '/assets/ic_mimore_mark.png',
    bg: 'obsidian',
    masked: true,
    note: '256×256 · dynamic accent',
  },
];
