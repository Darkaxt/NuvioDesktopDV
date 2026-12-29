const { after, before, test } = require("node:test");
const assert = require("node:assert/strict");
const { pathToFileURL } = require("node:url");
const { resolve } = require("node:path");
const playwright = require("playwright-core");

const controls = pathToFileURL(resolve(__dirname, "../../desktopMain/resources/player-ui/controls.html")).href;
let browser;

before(async () => {
  browser = await playwright[process.env.PLAYER_BROWSER || "chromium"].launch({
    executablePath: process.env.PLAYER_EXECUTABLE,
  });
});

after(() => browser?.close());

async function player(t, options) {
  const page = await browser.newPage(options);
  t.after(() => page.close());
  page.setDefaultTimeout(3000);
  await page.clock.install();
  await page.addInitScript(() => {
    window.events = [];
    window.chrome ??= {};
    window.chrome.webview = { postMessage: message => window.events.push(message) };
  });
  await page.goto(controls);
  await page.evaluate(() => {
    window.playerControls({ controlsVisible: true, holdToSpeedEnabled: true });
    window.playerUpdate({ duration: 100, position: 30, paused: false, volumeLevel: 0.5 });
    window.events.length = 0;
  });
  return page;
}

const hidden = page => page.locator("#playerRoot").evaluate(el => el.classList.contains("chrome-hidden"));
const commands = page => page.evaluate(() => window.events.splice(0).map(e => e.type)
  .filter(type => type !== "keepChromeVisible" && type !== "cursorActivity"));

test("the wheel adjusts volume off the timeline and seeks over it or with shift", async t => {
  const page = await player(t);
  for (const selector of ["#volumeSlider", "#volumeButton", "#playerRoot"]) {
    await page.dispatchEvent(selector, "wheel", { deltaY: 100 });
    assert.deepEqual(await commands(page), ["volumeChange"]);
  }
  await page.dispatchEvent("#seek", "wheel", { deltaY: 100 });
  await page.dispatchEvent("#playerRoot", "wheel", { deltaY: 100, shiftKey: true });
  assert.deepEqual(await commands(page), ["scrubFinish", "scrubFinish"]);
  await page.dispatchEvent("#playerRoot", "wheel", { deltaX: 4, deltaY: 0.5 });
  await page.dispatchEvent("#playerRoot", "wheel", { deltaY: 3, ctrlKey: true });
  assert.deepEqual(await commands(page), []);
});

test("motion reveals idle controls immediately and restarts the timer over video", async t => {
  const page = await player(t);
  await page.clock.runFor(3600);
  assert.equal(await hidden(page), true);
  await page.mouse.move(600, 320);
  assert.equal(await hidden(page), false);
  await page.clock.runFor(3000);
  await page.mouse.move(650, 330);
  await page.clock.runFor(900);
  assert.equal(await hidden(page), false);
  await page.clock.runFor(2800);
  assert.equal(await hidden(page), true);
});

test("pointer hover holds controls until the pointer leaves the button", async t => {
  const page = await player(t);
  await page.click("#volumeButton");
  await page.clock.runFor(3600);
  assert.equal(await hidden(page), false);
  await page.mouse.move(500, 300);
  await page.clock.runFor(3600);
  assert.equal(await hidden(page), true);
});

test("arrow keys adjust a focused volume slider without seeking", async t => {
  const page = await player(t);
  await page.focus("#volumeSlider");
  await page.keyboard.press("ArrowRight");
  assert.deepEqual(await commands(page), ["volumeChange"]);
  await page.focus("#playerRoot");
  await page.keyboard.press("ArrowRight");
  assert.deepEqual(await commands(page), ["keyboardSeekForward"]);
});

test("external player handoff is available only on supported streams", async t => {
  const page = await player(t);
  const external = page.locator("#externalPlayerButton");
  assert.equal(await external.isVisible(), false);
  await page.evaluate(() => window.playerControls({ showExternalPlayer: true, externalPlayerLabel: "Open in VLC" }));
  assert.equal(await external.getAttribute("aria-label"), "Open in VLC");
  assert.equal(await external.getAttribute("title"), "Open in VLC");
  await external.click();
  assert.deepEqual(await commands(page), ["external"]);
  await page.evaluate(() => window.playerControls({ showExternalPlayer: false }));
  assert.equal(await external.isVisible(), false);
});

test("space activates a focused button and only toggles playback on the video", async t => {
  const page = await player(t);
  await page.focus("#volumeButton");
  await page.keyboard.press("Space");
  assert.deepEqual(await commands(page), ["volumeChangeTemporary"]);
  await page.focus("#playerRoot");
  await page.keyboard.press("Space");
  assert.deepEqual(await commands(page), ["setPlaybackStateQuiet"]);
});

test("the first touch reveals hidden controls without pausing playback", async t => {
  const page = await player(t, { hasTouch: true });
  await page.clock.runFor(3600);
  assert.equal(await hidden(page), true);
  await commands(page);
  await page.touchscreen.tap(540, 300);
  await page.clock.runFor(300);
  assert.equal(await hidden(page), false);
  assert.deepEqual(await commands(page), []);
  await page.touchscreen.tap(700, 300);
  await page.clock.runFor(300);
  assert.deepEqual(await commands(page), ["setPlaybackStateQuiet"]);
});

test("Tab reveals video controls and holds them while keyboard focus is inside", async t => {
  const page = await player(t);
  await page.clock.runFor(3600);
  await page.keyboard.press("Tab");
  assert.equal(await hidden(page), false);
  await page.focus("#volumeSlider");
  await page.clock.runFor(3600);
  assert.equal(await hidden(page), false);
  await page.focus("#playerRoot");
  await page.clock.runFor(3600);
  assert.equal(await hidden(page), true);
});

test("Space restores the original speed on release or focus loss", async t => {
  const page = await player(t);
  for (const blur of [false, true]) {
    await page.keyboard.down("Space");
    await page.clock.runFor(300);
    if (blur) await page.evaluate(() => window.dispatchEvent(new Event("blur")));
    await page.keyboard.up("Space");
    assert.deepEqual(await page.evaluate(() => window.events.splice(0)
      .filter(event => event.type === "setPlaybackSpeed" || event.type === "setPlaybackStateQuiet")
      .map(event => [event.type, event.value])), [["setPlaybackSpeed", 2], ["setPlaybackSpeed", 1]]);
  }
});

test("the wheel leaves scrolling inside player menus alone", async t => {
  const page = await player(t);
  await page.keyboard.press("a");
  await commands(page);
  await page.dispatchEvent("#audioTrackList", "wheel", { deltaY: 100 });
  assert.deepEqual(await commands(page), []);
});

test("source rows draw labels in the pack's template look and keep theme text on a clear fill", async t => {
  const page = await player(t);
  const look = {
    text: "BIG FILE", font: "", color: "#ffcc00", plate: true, left: "data:,", mid: "data:,", right: "data:,",
    strip: "", stripAspect: null, stripPeriod: null, leftWidth: 3, rightWidth: 2, textStart: 1, textEnd: 2,
    capTop: 4, capHeight: 8, fontSize: 11,
  };
  await page.evaluate(look => {
    window.playerControls({ sourceItems: [{ index: 0, label: "Release", badges: [
      { name: "Big file", tagStyle: "filled", look },
      { name: "Available", tagStyle: "label" },
      { name: "HDR", tagStyle: "filled", tagColor: "#00FFFFFF" },
    ] }] });
    openPlayerModal("sources");
  }, look);
  await page.clock.runFor(100);
  const chips = await page.$$eval(".stream-badge-row .stream-badge-chip-container", nodes => nodes.map(node => ({
    text: node.textContent,
    parts: node.firstElementChild ? node.firstElementChild.children.length : 0,
    color: getComputedStyle([...node.querySelectorAll("span")].find(span => !span.children.length) || node).color,
    background: node.style.backgroundColor,
  })));
  assert.equal(chips.length, 3);
  assert.deepEqual([chips[0].text, chips[0].parts, chips[0].color], ["BIG FILE", 3, "rgb(255, 204, 0)"]);
  assert.equal(chips[1].text, "Available");
  assert.match(chips[1].background, /theme-surface-popover/);
  const theme = await page.evaluate(() => getComputedStyle(document.documentElement).getPropertyValue("--theme-text-primary").trim());
  assert.equal(chips[2].text, "HDR");
  assert.notEqual(chips[2].color, "rgb(0, 0, 0)", theme);
});

test("a source row that grows after a late badge font pushes the rows below it down", async t => {
  const page = await player(t);
  await page.evaluate(() => {
    window.playerControls({ sourceItems: [{ index: 0, label: "One" }, { index: 1, label: "Two" }] });
    openPlayerModal("sources");
  });
  await page.clock.runFor(200);
  const layout = () => page.$$eval(".source-virtual-row", rows => rows.map(row => ({
    top: new DOMMatrix(getComputedStyle(row).transform).m42, height: row.getBoundingClientRect().height,
  })));
  const [before0, before1] = await layout();
  // The first row ends up 40 px taller and stays so across re-renders, as a late font leaves it.
  await page.evaluate(height => {
    const style = document.createElement("style");
    style.textContent = `.source-virtual-spacer > .source-virtual-row:first-child > * { min-height: ${height}px; }`;
    document.head.appendChild(style);
    window.dispatchEvent(new Event("badgetemplateplaced"));
  }, before0.height + 40);
  await page.clock.runFor(200);
  const [first, second] = await layout();
  assert.ok(Math.abs(second.top - before1.top - 40) <= 1, JSON.stringify([before0, before1, first, second]));
  assert.ok(Math.abs((second.top - first.top - first.height) - (before1.top - before0.top - before0.height)) <= 1);
});

test("the media labels never cover a button, the party pill, the skip button or the title", async t => {
  const page = await player(t);
  const names = ["1080p", "12-BIT COLOR", "WEB", "AVC", "DOLBY DIGITAL PLUS WITH ATMOS", "2.0", "ENGLISH"];
  // The last value: how many of the seven labels must show at least.
  for (const [width, height, size, party, atLeast] of [
    [3440, 1440, 32, true, 7], [1920, 1080, 32, true, 7], [1280, 720, 32, true, 7], [1280, 720, 32, false, 7],
    [700, 420, 22, true, 7], [560, 350, 32, false, 0], [490, 350, 32, true, 0], [560, 280, 32, true, 0], [400, 600, 22, true, 1],
  ]) {
    const at = JSON.stringify([width, height, size, party]);
    await page.setViewportSize({ width, height });
    await page.evaluate(([names, size, party]) => {
      window.playerControls({ title: "A title that is long enough for a second line in a small window ".repeat(2), episodeText: "S1 E3",
        badgeImageHeight: size, skipPromptVisible: true, skipPromptLabel: "Skip",
        badges: names.map(name => ({ name, tagStyle: "filled", tagColor: "#334155" })) });
      document.querySelectorAll(".header-actions .header-button").forEach(button => { button.hidden = false; });
      document.getElementById("playerRoot").classList.toggle("party-pill-visible", party);
      document.getElementById("partyPill").classList.toggle("visible", party);
      document.getElementById("partyPillText").textContent = "Waiting for four other people to be ready to play this";
      document.getElementById("partyPillStack").style.cssText = "width: 100px; height: 28px";
    }, [names, size, party]);
    // Moving keeps the controls from hiding while the sizes are checked.
    await page.mouse.move(width / 2, height / 2 - 1);
    await page.mouse.move(width / 2, height / 2);
    await page.waitForTimeout(400);
    const { labels, others, overlaps } = await page.evaluate(() => {
      const clip = document.getElementById("playerBadges").getBoundingClientRect();
      const labels = [...document.querySelectorAll(".player-badge")].filter(el => getComputedStyle(el).visibility === "visible")
        .map(el => el.getBoundingClientRect()).filter(box => box.top < clip.bottom - 1);
      const partlyCut = labels.filter(box => box.bottom > clip.bottom + 1 || box.right > innerWidth);
      const pill = document.querySelector(".party-pill.visible");
      const others = [...document.querySelectorAll(".header-actions, #skipPrompt, #title")]
        .concat(pill || []).map(el => [el.id || el.className, el.getBoundingClientRect()]);
      const hit = (a, b) => a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom;
      const actions = document.querySelector(".header-actions").getBoundingClientRect();
      return {
        labels: labels.length, others: others.length,
        overlaps: others.filter(([, box]) => labels.some(label => hit(label, box))).map(([name]) => name)
          .concat(partlyCut.length ? "cut label" : [], pill && hit(pill.getBoundingClientRect(), actions) ? "pill on buttons" : []),
      };
    });
    assert.deepEqual(overlaps, [], at);
    assert.ok(labels >= atLeast && others >= 3, `${at} ${labels}`);
    assert.equal(await page.locator("#skipPrompt").evaluate(el => el.classList.contains("visible")), true, at);
    if (height === 420) {
      await page.evaluate(() => { window.events.length = 0; });
      await page.evaluate(() => window.playerControls({ badges: [{ name: "WEB", tagStyle: "filled", tagColor: "#334155" }] }));
      await page.mouse.dblclick(645, 80);
      assert.ok((await commands(page)).includes("toggleFullscreen"), at);
    }
  }
});

test("labels whose art loads late still all show", async t => {
  const page = await player(t, { viewport: { width: 700, height: 420 } });
  let arrive;
  const arrived = new Promise(resolve => { arrive = resolve; });
  await page.route("https://badges.test/**", async route => {
    await arrived;
    await route.fulfill({ contentType: "image/svg+xml", body: '<svg xmlns="http://www.w3.org/2000/svg" width="96" height="22"/>' });
  });
  await page.evaluate(() => {
    window.playerControls({ badgeImageHeight: 22, badges: [1, 2, 3, 4, 5, 6, 7].map(i => ({ name: `Label ${i}`, imageUrl: `https://badges.test/${i}.svg` })) });
    document.getElementById("playerRoot").classList.add("party-pill-visible");
  });
  const clipped = () => page.locator("#playerBadges").evaluate(el => el.scrollHeight - el.clientHeight);
  arrive();
  await page.waitForFunction(() => [...document.querySelectorAll(".player-badge img")].every(image => image.naturalWidth > 0));
  await page.waitForTimeout(100);
  const rows = await page.$$eval(".player-badge", chips => new Set(chips.map(chip => chip.offsetTop)).size);
  assert.ok(rows > 1, `${rows}`);
  assert.ok(await clipped() <= 1, `${await clipped()}`);
});

test("only labels with the same gap between all of them, also when a picture fails to load", async t => {
  const page = await player(t, { viewport: { width: 1920, height: 1080 } });
  await page.route("https://badges.test/**", route => route.request().url().endsWith("/good.svg")
    ? route.fulfill({ contentType: "image/svg+xml", body: '<svg xmlns="http://www.w3.org/2000/svg" width="96" height="22"/>' })
    : route.abort());
  // As the app sends them: video, then audio. A failed picture without a name leaves nothing behind.
  await page.evaluate(() => window.playerControls({ badgeImageHeight: 22, badges: [
    { name: "1080p", tagStyle: "filled", tagColor: "#334155" },
    { name: "HEVC", imageUrl: "https://badges.test/good.svg" },
    { name: "", imageUrl: "https://badges.test/missing.svg" },
    { name: "Atmos", imageUrl: "https://badges.test/missing.svg" },
    { name: "", imageUrl: "https://badges.test/missing.svg" },
    { name: "ENGLISH", tagStyle: "filled", tagColor: "#334155" },
  ] }));
  await page.waitForFunction(() => document.getElementById("playerBadges").children.length === 4 &&
    [...document.querySelectorAll(".player-badge img")].every(image => image.naturalWidth > 0));
  const { labels, gap } = await page.locator("#playerBadges").evaluate(el => ({
    gap: parseFloat(getComputedStyle(el).columnGap),
    labels: [...el.children].map(child => {
      const { left, right } = child.getBoundingClientRect();
      return { name: child.textContent || child.querySelector("img").alt, isLabel: child.classList.contains("player-badge"), left, right };
    }),
  }));
  assert.deepEqual(labels.map(label => label.name), ["1080p", "HEVC", "Atmos", "ENGLISH"]);
  assert.ok(labels.every(label => label.isLabel));
  for (let i = 1; i < labels.length; i++) {
    assert.ok(Math.abs(labels[i].left - labels[i - 1].right - gap) < 0.1, JSON.stringify([gap, labels]));
  }
});

test("the media labels sit at the top left, grow with the window and keep clear of the buttons", async t => {
  const page = await player(t, { viewport: { width: 3440, height: 1440 } });
  const names = ["1080p", "12-BIT", "WEB", "AVC", "AAC", "2.0", "ENGLISH"];
  await page.evaluate(names => window.playerControls({ title: "Title", badgeImageHeight: 22, badges: names.map(name => ({
    name, tagStyle: "filled", tagColor: "#334155",
  })) }), names);
  const box = selector => page.locator(selector).first().evaluate(el => {
    const { left, top, right, bottom, height } = el.getBoundingClientRect();
    return { left, top, right, bottom, height };
  });
  const shown = () => page.locator("#playerBadges").evaluate(el => {
    getComputedStyle(el).opacity;
    el.getAnimations().forEach(animation => animation.finish());
    return el.checkVisibility() && getComputedStyle(el).opacity !== "0";
  });
  const tall = await box(".player-badge");
  assert.ok(tall.left < 60 && tall.bottom < 90, JSON.stringify(tall));
  assert.ok(Math.abs(tall.height - 45.6) < 1, JSON.stringify(tall));
  await page.setViewportSize({ width: 700, height: 420 });
  const [labels, buttons, small] = [await box("#playerBadges"), await box(".header-actions"), await box(".player-badge")];
  assert.ok(labels.right <= buttons.left, JSON.stringify([labels, buttons]));
  assert.ok(Math.abs(small.height - 33.5) < 1, JSON.stringify(small));
  assert.equal(await shown(), true);
  for (const name of ["parental-visible", "chrome-hidden", "info-open", "error-active", "pip-mode"]) {
    await page.locator("#playerRoot").evaluate((el, name) => { el.className = `player ${name}`; }, name);
    assert.equal(await shown(), false, name);
  }
});

const enhancement = (overrides = {}) => ({
  visible: true, panelTitle: "Enhancements", picture: "1920×1080 SDR → 3440×1440", performance: "Last 10 s: 0 dropped, 0 late",
  recommendedLabel: "Recommended for this video", choiceLabels: ["Auto", "Off", "On"], originalLabel: "Hold to show the original",
  groups: [
    { title: "Motion", rows: [
      { id: "svp", label: "SVP 4", choice: 1, running: false, recommended: true, detail: "", warning: "" },
      { id: "target_fps", label: "Target frame rate", choice: 2, running: false, recommended: false, detail: "", warning: "",
        options: ["Auto", "164.9", "82.5", "55", "41.2"] },
    ] },
    { title: "Upscaling", rows: [
      { id: "ewa_lanczos", label: "EWA Lanczos Sharp", choice: 0, running: false, recommended: true, detail: "FSRCNNX is used", warning: "" },
      { id: "fsrcnnx", label: "FSRCNNX", choice: 2, running: true, recommended: false, detail: "", warning: "" },
    ] },
  ],
  animationAvailable: true, animationLabel: "Animation", animationDescription: "", animationChecked: false, animationError: "",
  ...overrides,
});
const showEnhancements = (page, model) => page.evaluate(value => window.playerControls({ enhancement: value }), model);

test("the first arrow key goes to a choice of the Enhancements menu", async t => {
  const page = await player(t);
  await showEnhancements(page, enhancement());
  await page.waitForSelector("#enhancementModal .enhancement-row");
  await page.keyboard.press("ArrowDown");
  assert.equal(await page.evaluate(() => document.activeElement.className), "enhancement-choice selected");
  const first = await page.evaluate(() => document.activeElement.textContent);
  await page.keyboard.press("ArrowRight");
  assert.notEqual(await page.evaluate(() => document.activeElement.textContent), first);
});

test("each enhancement has its own choice, and live figures keep the focus", async t => {
  const page = await player(t);
  await showEnhancements(page, enhancement());
  await page.waitForSelector("#enhancementModal .enhancement-row");
  const choice = (id, index) => page.locator(`[data-feature="${id}"] .enhancement-choice`).nth(index);
  assert.equal(await choice("svp", 1).getAttribute("aria-pressed"), "true");
  assert.equal(await choice("fsrcnnx", 2).getAttribute("aria-pressed"), "true");
  await page.evaluate(() => { window.events.length = 0; });
  await choice("svp", 2).click();
  await choice("fsrcnnx", 1).click();
  const sent = await page.evaluate(() => window.events.filter(e => e.type.startsWith("enhancement")));
  assert.deepEqual(sent, [{ type: "enhancement:svp", value: 2 }, { type: "enhancement:fsrcnnx", value: 1 }]);
  await choice("fsrcnnx", 1).focus();
  await showEnhancements(page, enhancement({ performance: "Last 10 s: 9 dropped, 0 late" }));
  assert.equal(await page.locator("#enhancementPerformance").textContent(), "Last 10 s: 9 dropped, 0 late");
  assert.equal(await choice("fsrcnnx", 1).evaluate(el => el === document.activeElement), true);
});

test("the target frame rate offers this video's own rates", async t => {
  const page = await player(t);
  await showEnhancements(page, enhancement());
  const rates = page.locator('[data-feature="target_fps"] .enhancement-choice');
  assert.deepEqual(await rates.allTextContents(), ["Auto", "164.9", "82.5", "55", "41.2"]);
  assert.equal(await rates.nth(2).getAttribute("aria-pressed"), "true");
  await page.evaluate(() => { window.events.length = 0; });
  await rates.nth(3).click();
  assert.deepEqual(await page.evaluate(() => window.events.filter(e => e.type.startsWith("enhancement"))), [{ type: "enhancement:target_fps", value: 3 }]);
});

test("the original picture shows only while its button is held", async t => {
  const page = await player(t);
  await showEnhancements(page, enhancement());
  const original = () => page.evaluate(() => window.events.splice(0).filter(e => e.type === "enhancementOriginal").map(e => e.value));
  await page.locator("#enhancementOriginalButton").scrollIntoViewIfNeeded();
  await page.locator("#enhancementOriginalButton").hover();
  await page.mouse.down();
  assert.deepEqual(await original(), [1]);
  await page.mouse.move(5, 5);
  await page.mouse.up();
  assert.deepEqual(await original(), [0]);
  await page.locator("#enhancementOriginalButton").focus();
  await page.keyboard.down("Space");
  await page.keyboard.up("Space");
  assert.deepEqual(await original(), [1, 0]);
});
