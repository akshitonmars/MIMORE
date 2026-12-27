(function () {
  if (window.MimoreDomBridge && window.MimoreDomBridge.__version === 1) {
    return;
  }

  var MAX_NODES = 60;
  var MAX_BODY_TEXT = 1200;
  var MAX_ARTICLE_TEXT = 3500;

  function cleanText(s) {
    if (!s) return "";
    return String(s).replace(/\s+/g, " ").trim();
  }

  function isVisible(el) {
    if (!el || el.nodeType !== 1) return false;
    var style = window.getComputedStyle(el);
    if (!style || style.display === "none" || style.visibility === "hidden" || parseFloat(style.opacity || "1") === 0) {
      return false;
    }
    var rect = el.getBoundingClientRect();
    if (rect.width < 8 || rect.height < 8) return false;
    var vh = window.innerHeight || document.documentElement.clientHeight || 800;
    var vw = window.innerWidth || document.documentElement.clientWidth || 400;
    if (rect.bottom < -4 || rect.top > vh + 4 || rect.right < -4 || rect.left > vw + 4) return false;
    return true;
  }

  function getLabel(el) {
    var aria = cleanText(el.getAttribute("aria-label"));
    if (aria) return aria;
    var title = cleanText(el.getAttribute("title"));
    if (title) return title;
    var alt = cleanText(el.getAttribute("alt"));
    if (alt) return alt;
    var placeholder = cleanText(el.getAttribute("placeholder"));
    if (placeholder) return placeholder;
    var txt = cleanText(el.innerText || el.textContent);
    if (txt) return txt;
    var val = cleanText(el.value);
    return val;
  }

  function extractBodyText(maxLen) {
    try {
      var root = document.querySelector("article") || document.querySelector("main") || document.body;
      if (!root) return "";
      var clone = root.cloneNode(true);
      var noise = clone.querySelectorAll("script,style,noscript,svg,nav,footer,header,aside,[aria-hidden='true']");
      for (var i = 0; i < noise.length; i++) {
        if (noise[i].parentNode) noise[i].parentNode.removeChild(noise[i]);
      }
      var text = cleanText(clone.innerText || clone.textContent || "");
      return text.slice(0, maxLen);
    } catch (e) {
      return cleanText(document.body && document.body.innerText ? document.body.innerText : "").slice(0, maxLen);
    }
  }

  function clearOldIds() {
    var prev = document.querySelectorAll("[data-mimore-id]");
    for (var i = 0; i < prev.length; i++) {
      prev[i].removeAttribute("data-mimore-id");
    }
  }

  function extractState() {
    clearOldIds();
    var selector = [
      "a[href]",
      "button",
      "input:not([type='hidden'])",
      "textarea",
      "select",
      "[role='button']",
      "[role='link']",
      "[role='tab']",
      "[contenteditable='true']"
    ].join(",");

    var candidates = document.querySelectorAll(selector);
    var lines = [];
    var id = 1;

    var scrollY = window.scrollY || document.documentElement.scrollTop || 0;
    var docH = Math.max(
      document.body ? document.body.scrollHeight : 0,
      document.documentElement ? document.documentElement.scrollHeight : 0
    );
    var viewH = window.innerHeight || 800;
    var canUp = scrollY > 40;
    var canDown = scrollY + viewH < docH - 40;

    lines.push(
      "DRIVER=INTERNAL_BROWSER PAGE_URL=" + (location.href || "") +
      " PAGE_TITLE=" + JSON.stringify(cleanText(document.title || "")) +
      " SCROLLABLE_UP=" + canUp +
      " SCROLLABLE_DOWN=" + canDown
    );

    for (var i = 0; i < candidates.length && id <= MAX_NODES; i++) {
      var el = candidates[i];
      if (el.disabled || el.getAttribute("aria-disabled") === "true") continue;
      if (!isVisible(el)) continue;

      var tag = el.tagName.toLowerCase();
      var role = (el.getAttribute("role") || "").toLowerCase();
      var isEditable = tag === "input" || tag === "textarea" || tag === "select" || el.isContentEditable;
      var label = getLabel(el).slice(0, 90);
      if (!label && !isEditable) continue;

      el.setAttribute("data-mimore-id", String(id));
      if (isEditable) {
        var placeholder = cleanText(el.getAttribute("placeholder") || "").slice(0, 50);
        var currentVal = cleanText(el.value || el.innerText || "").slice(0, 50);
        var inputType = tag === "input" ? (el.getAttribute("type") || "text") : tag;
        lines.push(
          "#" + id + " Input(" + inputType + ") [EDITABLE]" +
          (placeholder ? " placeholder=" + JSON.stringify(placeholder) : "") +
          " value=" + JSON.stringify(currentVal)
        );
      } else {
        var kind = tag === "a" || role === "link" ? "Link" : (role === "tab" ? "Tab" : "Button");
        lines.push("#" + id + " " + kind + " [CLICKABLE] " + JSON.stringify(label));
      }
      id++;
    }

    var bodyText = extractBodyText(MAX_BODY_TEXT);
    if (bodyText) {
      lines.push("TEXT: " + JSON.stringify(bodyText));
    }
    return lines.join("\n");
  }

  function setNativeValue(el, value) {
    var proto = el.tagName.toLowerCase() === "textarea"
      ? window.HTMLTextAreaElement.prototype
      : window.HTMLInputElement.prototype;
    var desc = Object.getOwnPropertyDescriptor(proto, "value");
    if (desc && desc.set) {
      desc.set.call(el, value);
    } else {
      el.value = value;
    }
    el.dispatchEvent(new Event("input", { bubbles: true }));
    el.dispatchEvent(new Event("change", { bubbles: true }));
  }

  function executeAction(rawJson) {
    try {
      var cmd = typeof rawJson === "string" ? JSON.parse(rawJson) : rawJson;
      var action = String(cmd.action || "").toLowerCase();

      if (action === "extract_page") {
        return JSON.stringify({
          ok: true,
          action: "extract_page",
          url: location.href,
          title: cleanText(document.title || ""),
          text: extractBodyText(MAX_ARTICLE_TEXT)
        });
      }

      if (action === "scroll") {
        var dir = String(cmd.direction || "down").toLowerCase();
        var delta = Math.round((window.innerHeight || 700) * 0.75) * (dir === "up" ? -1 : 1);
        window.scrollBy({ top: delta, behavior: "smooth" });
        return JSON.stringify({ ok: true, action: "scroll", direction: dir });
      }

      var nodeId = cmd.node_id;
      if (nodeId === null || nodeId === undefined || nodeId === "") {
        return JSON.stringify({ ok: false, error: "Missing node_id" });
      }
      var el = document.querySelector('[data-mimore-id="' + String(nodeId).replace(/^#/, "") + '"]');
      if (!el) {
        return JSON.stringify({ ok: false, error: "Element #" + nodeId + " not found" });
      }

      try { el.scrollIntoView({ block: "center", inline: "center" }); } catch (e) {}

      if (action === "tap") {
        el.focus && el.focus();
        el.dispatchEvent(new MouseEvent("mousedown", { bubbles: true, cancelable: true }));
        el.dispatchEvent(new MouseEvent("mouseup", { bubbles: true, cancelable: true }));
        el.click();
        return JSON.stringify({ ok: true, action: "tap", node_id: nodeId });
      }

      if (action === "type") {
        var text = String(cmd.text || "");
        el.focus && el.focus();
        if (el.isContentEditable) {
          el.innerText = text;
          el.dispatchEvent(new Event("input", { bubbles: true }));
          el.dispatchEvent(new Event("change", { bubbles: true }));
        } else {
          setNativeValue(el, text);
        }
        if (cmd.submit) {
          el.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", code: "Enter", keyCode: 13, which: 13, bubbles: true }));
          el.dispatchEvent(new KeyboardEvent("keypress", { key: "Enter", code: "Enter", keyCode: 13, which: 13, bubbles: true }));
          el.dispatchEvent(new KeyboardEvent("keyup", { key: "Enter", code: "Enter", keyCode: 13, which: 13, bubbles: true }));
          if (el.form) {
            if (typeof el.form.requestSubmit === "function") el.form.requestSubmit();
            else el.form.submit();
          }
        }
        return JSON.stringify({ ok: true, action: "type", node_id: nodeId, length: text.length });
      }

      return JSON.stringify({ ok: false, error: "Unsupported DOM action: " + action });
    } catch (err) {
      return JSON.stringify({ ok: false, error: String(err && err.message ? err.message : err) });
    }
  }

  window.MimoreDomBridge = {
    __version: 1,
    extractState: extractState,
    executeAction: executeAction
  };
})();
