// One press at a time on a draggable part of the player: the first primary contact owns the gesture until it is
// released, and an interrupted one (pointercancel, lost capture, blur) never counts as a tap or a swipe.
(function (scope) {
  "use strict";

  const TAP_SLOP = 8;

  // onMove runs once the press has left the tap slop. onEnd gets completed = false for an interruption.
  // Returns a function that interrupts the current press.
  const trackPrimaryPointer = (element, { onMove, onEnd }) => {
    let press = null;

    const finish = (completed, event) => {
      const ended = press;
      if (!ended) return;
      press = null;
      if (element.hasPointerCapture(ended.pointerId)) element.releasePointerCapture(ended.pointerId);
      onEnd?.({
        completed,
        dragged: ended.dragged,
        dx: ended.dx,
        target: ended.target,
        releasedInside: Boolean(event && element.contains(event.target)),
      });
    };
    const owns = event => press !== null && event.pointerId === press.pointerId;
    const follow = event => {
      press.dx = event.screenX - press.startX;
      if (Math.abs(press.dx) > TAP_SLOP || Math.abs(event.screenY - press.startY) > TAP_SLOP) press.dragged = true;
    };

    element.addEventListener("pointerdown", event => {
      // Button 0 is the left mouse button, a touch or the pen tip.
      if (!event.isPrimary || event.button !== 0) return;
      if (press && !owns(event)) return;
      finish(false);
      press = {
        pointerId: event.pointerId,
        startX: event.screenX,
        startY: event.screenY,
        target: event.target,
        dx: 0,
        dragged: false,
      };
    });
    // On the window, so a press that is released outside the element also ends.
    window.addEventListener("pointermove", event => {
      if (!owns(event)) return;
      const wasDragged = press.dragged;
      follow(event);
      if (!press.dragged) return;
      if (!wasDragged) element.setPointerCapture(event.pointerId);
      onMove?.({ dx: press.dx, event });
    }, true);
    window.addEventListener("pointerup", event => {
      if (!owns(event)) return;
      // The release can be the first event beyond the tap slop.
      follow(event);
      finish(true, event);
    }, true);
    window.addEventListener("pointercancel", event => {
      if (owns(event)) finish(false);
    }, true);
    element.addEventListener("lostpointercapture", event => {
      // A touch starts captured by the child it hit; that capture moves to the element when a drag starts.
      if (event.target === element && owns(event)) finish(false);
    });

    return () => finish(false);
  };

  // A tap activates the card; releasing it far enough to the right dismisses it. inset() is the card's distance
  // from the right edge. Returns a function that interrupts the current press.
  const attachSwipeCard = (card, { inset, onTap, onDismiss }) =>
    trackPrimaryPointer(card, {
      onMove: ({ dx }) => {
        card.style.right = `${inset() - Math.max(0, dx)}px`;
      },
      onEnd: ({ completed, dragged, dx, target, releasedInside }) => {
        const active = completed && card.classList.contains("visible");
        if (active && dragged && dx > inset() * 2) {
          onDismiss();
          card.classList.add("dismissed");
          window.setTimeout(() => {
            card.classList.remove("dismissed");
            card.style.right = "";
          }, 320);
          return;
        }
        card.style.right = "";
        if (active && !dragged && releasedInside) onTap(target);
      },
    });

  const api = { trackPrimaryPointer, attachSwipeCard };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  else Object.assign(scope, api);
})(globalThis);
