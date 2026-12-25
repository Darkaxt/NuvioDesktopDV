const assert = require("node:assert/strict");
const test = require("node:test");
const path = require("node:path");

const source = path.join(__dirname, "../../composeApp/src/desktopMain/resources/player-ui/pointer-gestures.js");

const emitter = () => {
  const listeners = {};
  return {
    addEventListener: (type, listener) => (listeners[type] ??= []).push(listener),
    fire: (type, event) => (listeners[type] || []).forEach(listener => listener(event)),
  };
};

const setup = () => {
  global.window = Object.assign(emitter(), { setTimeout: () => 0 });
  const captured = new Set();
  const classes = new Set(["visible"]);
  const exit = { name: "exit" };
  const card = Object.assign(emitter(), {
    style: { right: "" },
    classList: {
      add: name => classes.add(name),
      remove: name => classes.delete(name),
      contains: name => classes.has(name),
    },
    contains: target => target === card || target === exit,
    setPointerCapture: id => captured.add(id),
    hasPointerCapture: id => captured.has(id),
    releasePointerCapture: id => captured.delete(id),
  });
  const sent = [];
  const { attachSwipeCard } = require(source);
  const cancel = attachSwipeCard(card, {
    inset: () => 20,
    onTap: target => sent.push(target === exit ? "exit" : "play"),
    onDismiss: () => sent.push("dismiss"),
  });
  const event = (pointerType, x, extra = {}) => ({
    pointerType, pointerId: 1, isPrimary: true, button: 0, screenX: x, screenY: 0, target: card, ...extra,
  });
  return {
    card, exit, sent, cancel, captured, classes,
    down: (type, x, extra) => card.fire("pointerdown", event(type, x, extra)),
    move: (type, x, extra) => window.fire("pointermove", event(type, x, extra)),
    up: (type, x, extra) => window.fire("pointerup", event(type, x, extra)),
    interrupt: (type, x) => window.fire("pointercancel", event(type, x, { button: -1 })),
  };
};

for (const type of ["mouse", "touch", "pen"]) {
  test(`${type}: a tap plays, the exit target exits, a full swipe dismisses`, () => {
    let g = setup();
    g.down(type, 100); g.move(type, 104); g.up(type, 104);
    assert.deepEqual(g.sent, ["play"]);
    g = setup();
    g.down(type, 100, { target: g.exit }); g.up(type, 100, { target: g.exit });
    assert.deepEqual(g.sent, ["exit"]);
    g = setup();
    g.down(type, 100); g.move(type, 190);
    assert.equal(g.card.style.right, "-70px");
    g.up(type, 190);
    assert.deepEqual(g.sent, ["dismiss"]);
    assert.equal(g.captured.size, 0);
  });

  test(`${type}: an interrupted press sends nothing and restores the card (#80)`, () => {
    for (const end of ["pointercancel", "blur"]) {
      for (const distance of [0, 90]) {
        const g = setup();
        g.down(type, 100); g.move(type, 100 + distance);
        if (end === "blur") g.cancel(); else g.interrupt(type, 100 + distance);
        g.up(type, 100 + distance);
        assert.deepEqual(g.sent, []);
        assert.equal(g.card.style.right, "");
        assert.equal(g.captured.size, 0);
      }
    }
  });

  test(`${type}: a left drag or a swipe taken back does nothing (#82)`, () => {
    let g = setup();
    g.down(type, 100); g.move(type, 10); g.up(type, 10);
    assert.deepEqual(g.sent, []);
    g = setup();
    g.down(type, 100); g.move(type, 190); g.move(type, 100); g.up(type, 100);
    assert.deepEqual(g.sent, []);
    assert.equal(g.card.style.right, "");
  });

  test(`${type}: a release beyond the tap slop is a drag without an earlier move (#82)`, () => {
    for (const [x, screenY, expected] of [[90, 0, []], [100, 12, []], [150, 0, ["dismiss"]], [104, 0, ["play"]]]) {
      const g = setup();
      g.down(type, 100); g.move(type, 99); g.up(type, x, { screenY });
      assert.deepEqual(g.sent, expected);
      assert.equal(g.captured.size, 0);
    }
  });

  test(`${type}: other buttons do nothing (#81)`, () => {
    const g = setup();
    g.down(type, 100, { button: 2 }); g.up(type, 100, { button: 2 });
    assert.deepEqual(g.sent, []);
  });
}

test("a second contact cannot act or end the first one (#81)", () => {
  const g = setup();
  g.down("touch", 100);
  g.down("touch", 120, { pointerId: 2, isPrimary: false });
  g.up("touch", 120, { pointerId: 2, isPrimary: false });
  assert.deepEqual(g.sent, []);
  g.up("touch", 100);
  assert.deepEqual(g.sent, ["play"]);
});

test("a press released outside the card, or after it was hidden, does nothing and frees the card", () => {
  const g = setup();
  g.down("mouse", 100); g.up("mouse", 96, { target: {} });
  assert.deepEqual(g.sent, []);
  g.down("mouse", 100); g.classes.delete("visible"); g.up("mouse", 100);
  assert.deepEqual(g.sent, []);
  g.classes.add("visible");
  g.down("mouse", 100); g.up("mouse", 100);
  assert.deepEqual(g.sent, ["play"]);
});

test("a touch that starts on a child keeps its swipe when the capture moves to the card", () => {
  const g = setup();
  g.down("touch", 100, { target: g.exit }); g.move("touch", 150, { target: g.exit });
  g.card.fire("lostpointercapture", { pointerId: 1, target: g.exit });
  g.move("touch", 190); g.up("touch", 190);
  assert.deepEqual(g.sent, ["dismiss"]);
});

test("losing the card's own capture is an interruption", () => {
  const g = setup();
  g.down("touch", 100); g.move("touch", 190);
  g.card.fire("lostpointercapture", { pointerId: 1, target: g.card });
  g.up("touch", 190);
  assert.deepEqual(g.sent, []);
});
