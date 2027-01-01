"""
Always-on Mimore Monitors worker for Modal (Starter tier: 5 free cron jobs).

Deploy:
  modal secret create mimore-monitor-secret \
    MIMORE_BACKEND_URL=https://backend-xi-three-47.vercel.app \
    MONITOR_SECRET=<your_secret>
  modal deploy modal_worker/monitors.py
"""

import os
import re
from html import unescape
from typing import Any

import modal

image = modal.Image.debian_slim(python_version="3.12").pip_install("httpx")
app = modal.App("mimore-monitors", image=image)

URL_RE = re.compile(r"https?://[^\s<>\"'`)\]]+", re.IGNORECASE)
TAG_RE = re.compile(r"<[^>]+>")
WS_RE = re.compile(r"\s+")


def _strip_html(raw_html: str) -> str:
    cleaned = re.sub(r"<(script|style)[^>]*>.*?</\1>", " ", raw_html, flags=re.I | re.S)
    text = unescape(TAG_RE.sub(" ", cleaned))
    return WS_RE.sub(" ", text).strip()


def _fast_check_monitor(monitor: dict[str, Any]) -> str:
    """Fast HTTP-first check avoiding paid browser sessions whenever possible."""
    import httpx

    prompt = str(monitor.get("prompt") or "").strip()
    if not prompt:
        return ""

    url_match = URL_RE.search(prompt)
    if url_match:
        target_url = url_match.group(0).rstrip(".,;:!?)")
        try:
            with httpx.Client(timeout=12.0, follow_redirects=True) as client:
                resp = client.get(
                    target_url,
                    headers={"User-Agent": "Mozilla/5.0 (compatible; MimoreMonitor/1.0)"},
                )
            if resp.status_code == 200:
                text = _strip_html(resp.text)
                if text:
                    return f"Checked {target_url}: {text[:220]}"
        except Exception as exc:
            print(f"[mimore-monitors] direct fetch skipped for {target_url}: {exc}")

    # Lightweight DuckDuckGo HTML fallback for non-URL prompts (zero browser cost)
    try:
        with httpx.Client(timeout=12.0, follow_redirects=True) as client:
            resp = client.get(
                "https://html.duckduckgo.com/html/",
                params={"q": prompt},
                headers={"User-Agent": "Mozilla/5.0 (compatible; MimoreMonitor/1.0)"},
            )
        if resp.status_code == 200:
            snippets = re.findall(
                r'class="result__snippet"[^>]*>(.*?)</a>',
                resp.text,
                flags=re.I | re.S,
            )
            if snippets:
                top = _strip_html(snippets[0])
                if top:
                    return top[:240]
    except Exception as exc:
        print(f"[mimore-monitors] search fallback skipped: {exc}")

    return ""


@app.function(
    schedule=modal.Cron("0 */6 * * *"),
    secrets=[modal.Secret.from_name("mimore-monitor-secret")],
    timeout=180,
)
def run_due_monitors() -> dict[str, int]:
    import httpx

    base_url = os.environ["MIMORE_BACKEND_URL"].rstrip("/")
    secret = os.environ["MONITOR_SECRET"].strip()
    headers = {"Authorization": f"Bearer {secret}", "Content-Type": "application/json"}

    with httpx.Client(timeout=20.0) as client:
        due_resp = client.get(f"{base_url}/internal/monitors/due", headers=headers)
        due_resp.raise_for_status()
        monitors = due_resp.json().get("monitors") or []

    checked = 0
    changed_count = 0

    with httpx.Client(timeout=20.0) as client:
        for mon in monitors:
            monitor_id = str(mon.get("monitor_id") or "").strip()
            if not monitor_id:
                continue
            checked += 1
            prev_summary = str(mon.get("last_summary") or "").strip()
            fresh_summary = _fast_check_monitor(mon)
            changed = bool(
                fresh_summary
                and fresh_summary.lower() != prev_summary.lower()
            )
            if changed:
                changed_count += 1
            report_resp = client.post(
                f"{base_url}/internal/monitors/report",
                headers=headers,
                json={
                    "monitor_id": monitor_id,
                    "summary": fresh_summary or prev_summary,
                    "changed": changed,
                },
            )
            if report_resp.status_code >= 400:
                print(
                    f"[mimore-monitors] report failed for {monitor_id}: HTTP {report_resp.status_code}"
                )

    print(f"[mimore-monitors] completed checked={checked} changed={changed_count}")
    return {"checked": checked, "changed": changed_count}
