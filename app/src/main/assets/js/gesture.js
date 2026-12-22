
(function () {
  'use strict';

  const TUTORIAL_KEY = 'aura_gesture_tutorial_hidden';

  const CLICKABLE =
    'button, a, input, textarea, select, [role="button"], [data-module], [data-screen]';

  // =====================================================
  // CURSOR
  // =====================================================

  const cursor = document.createElement('div');
  cursor.id = 'gestureCursor';
  cursor.innerHTML = '<i></i>';
  document.body.appendChild(cursor);

  let hovered = null;
  let lastHoverCheck = 0;
  let lastHoverX = -1000;
  let lastHoverY = -1000;

  function targetAt(x, y) {
    const el = document.elementFromPoint(x, y);
    return el ? el.closest(CLICKABLE) : null;
  }

  function setHover(el) {
    if (el === hovered) return;

    if (hovered) {
      hovered.classList.remove('gesture-hover');
    }

    hovered = el;
  }

  // =====================================================
  // SMOOTH VERTICAL SCROLL ENGINE
  // =====================================================

  const SCROLL_GAIN = 3.0;
  const SCROLL_RESPONSE = 12;
  const SCROLL_MAX_SPEED = 1100;
  const SCROLL_DEADZONE = 0.00035;
  const SCROLL_FRICTION = 9;
  const CLICK_SCROLL_BLOCK_MS = 300;

  let scrollActive = false;
  let scrollLastTime = 0;
  let scrollVelocity = 0;
  let scrollBlockedUntil = 0;

  function resetScroll() {
    scrollActive = false;
    scrollLastTime = 0;
    scrollVelocity = 0;
  }

  function updateScroll(pinching, scrolling, scrollDy, now) {

    // Click always gets priority.
    if (now < scrollBlockedUntil) {
      resetScroll();
      return;
    }

    // Require a sustained pinch-scroll state.
    if (!pinching || !scrolling) {
      resetScroll();
      return;
    }

    // Initialize without a sudden jump.
    if (!scrollActive) {
      scrollActive = true;
      scrollLastTime = now;
      scrollVelocity = 0;
      return;
    }

    let dt = (now - scrollLastTime) / 1000;
    scrollLastTime = now;

    // Protect against irregular camera frame timing.
    dt = Math.max(0.008, Math.min(dt, 0.05));

    let movement = Number(scrollDy) || 0;

    // Ignore tiny tracking fluctuations.
    if (Math.abs(movement) < SCROLL_DEADZONE) {
      movement = 0;
    }

    // Calculate target scroll speed.
    let targetVelocity =
      movement * window.innerHeight * SCROLL_GAIN / dt;

    // Limit maximum speed.
    targetVelocity = Math.max(
      -SCROLL_MAX_SPEED,
      Math.min(SCROLL_MAX_SPEED, targetVelocity)
    );

    // Smooth acceleration and deceleration.
    const response = targetVelocity === 0
      ? SCROLL_FRICTION
      : SCROLL_RESPONSE;

    const alpha = 1 - Math.exp(-response * dt);

    scrollVelocity +=
      (targetVelocity - scrollVelocity) * alpha;

    // Remove tiny residual movements.
    if (Math.abs(scrollVelocity) < 2) {
      scrollVelocity = 0;
    }

    // Reverse direction:
    // Hand DOWN = page UP.
    // Hand UP = page DOWN.
    window.scrollBy(
      0,
      -scrollVelocity * dt
    );
  }

  // =====================================================
  // SWIPE CONTROL (UNCHANGED)
  // =====================================================

  const SWIPE_COOLDOWN = 900;
  const NEUTRAL_REQUIRED = 350;

  let swipeLocked = false;
  let lastSwipeTime = 0;
  let neutralStart = 0;

  function processSwipe(event, now) {

    if (event === 0) {
      if (swipeLocked) {
        if (neutralStart === 0) {
          neutralStart = now;
        }

        const neutralDuration = now - neutralStart;
        const cooldownDuration = now - lastSwipeTime;

        if (
          neutralDuration >= NEUTRAL_REQUIRED &&
          cooldownDuration >= SWIPE_COOLDOWN
        ) {
          swipeLocked = false;
          neutralStart = 0;
        }
      }

      return;
    }

    neutralStart = 0;

    if (event !== 2 && event !== 3) return;
    if (swipeLocked) return;

    swipeLocked = true;
    lastSwipeTime = now;

    if (window.AuraNav) {
      window.AuraNav.swipe(
        event === 2 ? 'left' : 'right'
      );
    }
  }

  // =====================================================
  // MAIN GESTURE UPDATE
  // =====================================================

  function update(
    present,
    u,
    v,
    pinching,
    event,
    scrollDy,
    scrolling
  ) {

    const now = performance.now();

    if (!present) {
      hideCursor();
      processSwipe(0, now);
      return;
    }

    const x = u * window.innerWidth;
    const y = v * window.innerHeight;

    cursor.style.transform =
      'translate3d(' + x + 'px,' + y + 'px,0)';

    cursor.classList.add('on');
    cursor.classList.toggle('pinch', !!pinching);
    cursor.classList.toggle('scroll', !!scrolling);

    // Cursor hover handling.
    const movedEnough =
      Math.abs(x - lastHoverX) >= 10 ||
      Math.abs(y - lastHoverY) >= 10;

    if (movedEnough || now - lastHoverCheck >= 55) {
      lastHoverX = x;
      lastHoverY = y;
      lastHoverCheck = now;

      setHover(targetAt(x, y));
    }

    // CLICK (UNCHANGED).
    if (event === 1) {
      scrollBlockedUntil = now + CLICK_SCROLL_BLOCK_MS;
      resetScroll();

      ripple(x, y);

      const target = targetAt(x, y);

      if (target) target.click();
    }

    // VERTICAL SCROLL ONLY.
    updateScroll(
      !!pinching,
      !!scrolling,
      scrollDy,
      now
    );

    // HORIZONTAL SWIPE (UNCHANGED).
    processSwipe(event, now);
  }

  // =====================================================
  // CURSOR RESET
  // =====================================================

  function hideCursor() {
    cursor.classList.remove('on', 'pinch', 'scroll');

    setHover(null);

    lastHoverX = -1000;
    lastHoverY = -1000;
    lastHoverCheck = 0;

    resetScroll();
  }

  function ripple(x, y) {
    const r = document.createElement('div');

    r.className = 'gesture-ripple';
    r.style.left = x + 'px';
    r.style.top = y + 'px';

    document.body.appendChild(r);

    setTimeout(() => r.remove(), 600);
  }

  // =====================================================
  // TUTORIAL AND CAMERA
  // =====================================================

  const tutorial = document.getElementById('gestureTutorial');

  let startAfterTutorial = false;

  function tutorialHidden() {
    try {
      return localStorage.getItem(TUTORIAL_KEY) === '1';
    } catch (e) {
      return false;
    }
  }

  function rememberHidden() {
    try {
      localStorage.setItem(TUTORIAL_KEY, '1');
    } catch (e) {}
  }

  function startCamera() {
    if (window.AURA_CAMERA) {
      window.AURA_CAMERA.startCamera();
    } else if (typeof toast === 'function') {
      toast('CAMERA BRIDGE NOT AVAILABLE');
    }
  }

  function showTutorial(startCameraAfter) {
    startAfterTutorial = !!startCameraAfter;

    if (tutorial) tutorial.classList.add('show');
  }

  function closeTutorial(dontShowAgain) {
    if (dontShowAgain) rememberHidden();

    if (tutorial) tutorial.classList.remove('show');

    if (startAfterTutorial) {
      startAfterTutorial = false;
      startCamera();
    }
  }

  function begin() {
    if (tutorialHidden()) {
      startCamera();
    } else {
      showTutorial(true);
    }
  }

  const okBtn = document.getElementById('tutOk');
  const neverBtn = document.getElementById('tutNever');

  if (okBtn) {
    okBtn.addEventListener('click', () => {
      closeTutorial(false);
    });
  }

  if (neverBtn) {
    neverBtn.addEventListener('click', () => {
      closeTutorial(true);
    });
  }

  // =====================================================
  // PUBLIC API
  // =====================================================

  window.AuraGesture = {
    update: update,
    stop: hideCursor,
    begin: begin,
    showTutorial: showTutorial
  };

})();
