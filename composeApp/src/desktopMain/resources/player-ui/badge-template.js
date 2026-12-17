// A label the badge pack has no badge for, drawn in the pack's template look like the stream card's
// StreamFallbackChip: a plate (the pack's left and right edges around a stretched middle, or a patterned strip
// cut to the label) or the pack's lettering alone. The app sends the look measured in px (PlayerControlBadgeLook).
(function () {
  "use strict";

  const measure = document.createElement("canvas").getContext("2d");
  const num = (value) => (Number.isFinite(Number(value)) ? Number(value) : 0);
  const fontFamily = (look) => (look.font ? `"Nuvio Badge ${look.font}", sans-serif` : "sans-serif");
  // Without a bundled font the card letters the label in bold.
  const fontSpec = (look) => `${look.font ? "" : "700 "}${num(look.fontSize)}px ${fontFamily(look)}`;

  const part = (url, style) => {
    const image = document.createElement("img");
    image.alt = "";
    image.draggable = false;
    image.style.cssText = `display:block;height:100%;object-fit:fill;${style}`;
    image.src = url;
    return image;
  };

  // Puts the capital letters capTop below the plate's top and capHeight tall (the card's capTopAt), and widens a
  // striped middle to whole stripe periods so the stripes run straight into the right edge.
  const place = (look, text, mid) => {
    if (!text.isConnected) return;
    measure.font = fontSpec(look);
    const metrics = measure.measureText("H");
    const ascent = metrics.fontBoundingBoxAscent;
    const descent = metrics.fontBoundingBoxDescent;
    if (ascent > 0) {
      const size = num(look.fontSize);
      const baseline = (size - (ascent + descent)) / 2 + ascent;
      text.style.transform = `translateY(${num(look.capTop) + num(look.capHeight) - baseline}px)`;
    }
    const period = num(look.stripPeriod);
    if (mid && look.strip && period > 0) {
      mid.style.width = "";
      const periods = Math.max(1, Math.ceil(text.offsetWidth / period));
      mid.style.width = `${Math.round(periods * period)}px`;
    }
  };

  window.createBadgeTemplateChip = (look) => {
    const chip = document.createElement("span");
    chip.style.cssText = "display:flex;height:16px;flex:none;";
    const text = document.createElement("span");
    text.textContent = look.text || "";
    text.style.cssText = `position:relative;display:block;white-space:nowrap;color:${look.color || "#fff"};` +
      `font:${fontSpec(look)};line-height:${num(look.fontSize)}px;` +
      `padding:0 ${num(look.textEnd)}px 0 ${num(look.textStart)}px;`;
    let mid = null;
    if (look.plate) {
      chip.appendChild(part(look.left, `width:${num(look.leftWidth)}px;`));
      mid = document.createElement("span");
      mid.style.cssText = "position:relative;display:flex;justify-content:center;height:100%;flex:none;";
      mid.appendChild(part(look.mid, "position:absolute;inset:0;width:100%;"));
      if (look.strip && num(look.stripAspect) > 0) {
        const clip = document.createElement("span");
        clip.style.cssText = "position:absolute;inset:0;overflow:hidden;";
        clip.appendChild(part(look.strip, `width:${16 * num(look.stripAspect)}px;max-width:none;`));
        mid.appendChild(clip);
      }
      mid.appendChild(text);
      chip.appendChild(mid);
      chip.appendChild(part(look.right, `width:${num(look.rightWidth)}px;`));
    } else {
      text.style.padding = "0";
      chip.appendChild(text);
    }
    // Placed once the row is on the page, and again once the pack's font has loaded.
    requestAnimationFrame(() => place(look, text, mid));
    if (document.fonts && look.font) {
      // The late font can change the label's width, so rows laid out before it are measured again.
      document.fonts.load(fontSpec(look)).then(() => {
        place(look, text, mid);
        if (text.isConnected) window.dispatchEvent(new Event("badgetemplateplaced"));
      }).catch(() => {});
    }
    return chip;
  };
})();
