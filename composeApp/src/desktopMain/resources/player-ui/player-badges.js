// NuvioDV: badge text and layout shared by the player's title badges and source rows (controls.js draws them).

// A badge without art (a filled text badge, or art that failed to load) shows its name, like the stream card.
const isTextBadge = (badge, imageUrl) =>
  !imageUrl && Boolean(badge.name) && String(badge.tagStyle || "").trim().toLowerCase() === "filled";

// The pack's own text colour wins; on a fill without one, black or white, whichever reads on that fill.
const badgeNameColor = (badge) => {
  const own = formatCssColor(badge.textColor);
  if (own) return own;
  if (String(badge.tagStyle || "").trim().toLowerCase() !== "filled") return null;
  if (!formatCssColor(badge.tagColor)) return null;
  const hex = String(badge.tagColor || "").trim().replace(/^#/, "");
  const rgb = hex.length === 3 ? hex.split("").map(c => c + c) : hex.length >= 6 ? hex.match(/../g).slice(-3) : null;
  if (!rgb || rgb.some(v => !/^[0-9a-f]{2}$/i.test(v))) return null;
  const [r, g, b] = rgb.map(v => parseInt(v, 16));
  return (0.299 * r + 0.587 * g + 0.114 * b) > 150 ? "#000000" : "#FFFFFF";
};

const showBadgeName = (container, badge, textClass) => {
  container.textContent = badge.name;
  container.classList.add(textClass);
  const color = badgeNameColor(badge);
  if (color) container.style.color = color;
};

// Shows the rows of labels that end above the skip button and the title, whole rows only.
const fitPlayerBadges = () => {
  const box = playerBadges.getBoundingClientRect();
  const inTheWay = [skipPrompt.classList.contains("visible") && skipPrompt, playbackMetadata].filter(Boolean)
    .map(element => element.getBoundingClientRect()).filter(rect => rect.height > 0).map(rect => rect.top);
  const room = Math.min(window.innerHeight, ...inTheWay) - 8 - box.top;
  const rowEnds = [...playerBadges.querySelectorAll(".player-badge")].map(chip => chip.getBoundingClientRect().bottom - box.top);
  const height = Math.max(0, ...rowEnds.filter(end => end <= room));
  playerBadges.style.maxHeight = `${height}px`;
  playerBadges.classList.toggle("no-room", rowEnds.length > 0 && height === 0);
};

window.addEventListener("DOMContentLoaded", () => {
  const observer = new ResizeObserver(fitPlayerBadges);
  [root, playerBadges, playbackMetadata, document.querySelector(".progress")].forEach(element => observer.observe(element));
  new MutationObserver(fitPlayerBadges).observe(playerBadges, { childList: true, subtree: true });
  skipPrompt.addEventListener("transitionend", fitPlayerBadges);
  // Late art widens its label, which can add a row below the cut without resizing anything above.
  playerBadges.addEventListener("load", fitPlayerBadges, true);
});
