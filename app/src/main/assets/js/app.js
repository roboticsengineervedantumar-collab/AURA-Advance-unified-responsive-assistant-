
const $ = id => document.getElementById(id);

const nav = $('sideNav');
const scrim = $('scrim');
const home = $('homeScreen');
const module = $('moduleScreen');
const matrix = $('moduleMatrix');

// Key of the module screen that is currently open (null on the home screen).
let currentModule = null;

const moduleInfo = {
  assistant: [
    'AI CORE',
    'Assistant interface foundation. AI engine is not connected yet.'
  ],

  vision: [
    'VISION CONTROL',
    'Camera and computer vision workspace.'
  ],

  lab3d: [
    '3D LAB',
    '3D workspace foundation.'
  ],

  mathematics: [
    'MATHEMATICS',
    'Mathematics workspace foundation.'
  ],

  doodle: [
    'DOODLE',
    'Drawing workspace foundation.'
  ],

  pcb: [
    'PCB DESIGNER',
    'PCB design workspace foundation.'
  ],

  electronics: [
    'ELECTRONICS',
    'Electronics workspace foundation.'
  ],

  physics: [
    'PHYSICS',
    'Physics workspace foundation.'
  ],

  phone: [
    'PHONE',
    'Phone tools workspace foundation.'
  ],

  robotics: [
    'ROBOTICS',
    'Robotics workspace foundation.'
  ],

  measurement: [
    'MEASUREMENT',
    'Measurement tools workspace foundation.'
  ],

  devlab: [
    'DEV LAB',
    'Developer tools workspace foundation.'
  ],

  projects: [
    'PROJECTS',
    'Project workspace foundation.'
  ],

  experiments: [
    'EXPERIMENTS',
    'Experiment workspace foundation.'
  ],

  command: [
    'COMMAND',
    'Command workspace foundation.'
  ]
};


// ---------------- SCREEN MANAGEMENT ----------------

function hideScreens() {
  home.classList.remove('active');
  module.classList.remove('active');
}

function closeNav() {
  nav.classList.remove('open');
  scrim.classList.remove('show');
}

function showHome(keepMatrixOpen = false) {

  currentModule = null;

  hideScreens();

  home.classList.add('active');

  closeNav();

  if (keepMatrixOpen) {
    setMatrixOpen(true);
  }

  window.scrollTo(0, 0);
}


// ---------------- MODULE MATRIX ----------------

function setMatrixOpen(open) {

  if (!matrix) return;

  matrix.classList.toggle('expanded', open);

  matrix.setAttribute(
    'aria-hidden',
    String(!open)
  );

  const reactorButton = $('reactorButton');

  if (reactorButton) {

    reactorButton.setAttribute(
      'aria-expanded',
      String(open)
    );

    reactorButton.setAttribute(
      'aria-label',
      open
        ? 'Collapse module matrix'
        : 'Expand module matrix'
    );
  }

  const caption = document.querySelector(
    '.reactor-caption'
  );

  if (caption) {

    caption.textContent = open
      ? 'TAP CORE TO CLOSE MODULES'
      : 'TAP CORE TO OPEN MODULES';
  }
}


// ---------------- CAMERA / VISION ----------------

function openVisionPanel() {

  closeNav();

  // The gesture module shows its tutorial first (until "don't show again"),
  // then starts the camera.
  if (window.AuraGesture) {

    window.AuraGesture.begin();

  } else if (window.AURA_CAMERA) {

    window.AURA_CAMERA.startCamera();

  } else {

    toast('CAMERA BRIDGE NOT AVAILABLE');
  }
}


// ---------------- OPEN MODULE ----------------

function openModule(key, slide) {

  // Vision opens only the floating camera panel.
  // It does not open the Day 2 module screen.

  if (key === 'vision') {
    openVisionPanel();
    return;
  }

  const item = moduleInfo[key] || moduleInfo.assistant;

  currentModule = key;

  hideScreens();

  module.classList.add('active');

  // Slide animation when switching modules with a swipe.
  module.classList.remove('slide-left', 'slide-right');

  if (slide) {
    void module.offsetWidth;
    module.classList.add('slide-' + slide);
  }

  $('moduleTitle').textContent = item[0];

  $('moduleDescription').textContent = item[1];

  $('modulePanel').innerHTML =
    'SYSTEM READY<br><small>Day 2 interface base. Module functionality has not been implemented yet.</small>';

  closeNav();

  window.scrollTo(0, 0);
}


// ---------------- TOAST ----------------

function toast(message) {

  const t = $('toast');

  if (!t) return;

  t.textContent = message;

  t.classList.add('show');

  clearTimeout(window.toastTimer);

  window.toastTimer = setTimeout(() => {

    t.classList.remove('show');

  }, 2200);
}


// ---------------- MENU ----------------

$('menuBtn').onclick = () => {

  nav.classList.add('open');

  scrim.classList.add('show');
};

$('closeNav').onclick = closeNav;

scrim.onclick = closeNav;


// ---------------- SIDEBAR NAVIGATION ----------------

document.querySelectorAll('[data-screen]').forEach(button => {

  button.addEventListener('click', () => {

    const screen = button.dataset.screen;

    if (screen === 'home') {

      showHome();

    } else if (screen === 'assistant') {

      openModule('assistant');

    } else if (screen === 'vision') {

      openModule('vision');

    } else if (screen === 'lab') {

      openModule('lab3d');

    } else if (screen === 'projects') {

      openModule('projects');
    }
  });
});


// ---------------- MODULE CARDS AND SHORTCUTS ----------------

document.querySelectorAll('[data-module]').forEach(button => {

  button.addEventListener('click', () => {

    openModule(button.dataset.module);
  });
});


// ---------------- BACK BUTTON ----------------

$('backBtn').onclick = () => showHome(true);


// ---------------- REACTOR ----------------

$('reactorButton').onclick = () => {

  setMatrixOpen(
    !matrix.classList.contains('expanded')
  );
};


// ---------------- GESTURE BUTTON ----------------

// Opens only the floating camera panel.
// Does not open the Vision module screen.

$('gestureBtn').onclick = () => {

  openVisionPanel();
};


// ---------------- GESTURE SWIPE NAVIGATION ----------------

// Modules a swipe cycles through (Vision opens the camera, so it is skipped).
const SWIPE_ORDER = Object.keys(moduleInfo).filter(k => k !== 'vision');

// true: hand moves left -> next module, hand moves right -> previous module.
const SWIPE_LEFT_IS_NEXT = true;

window.AuraNav = {

  swipe(direction) {

    if (!currentModule) {
      toast('OPEN A MODULE, THEN SWIPE TO SWITCH');
      return;
    }

    const count = SWIPE_ORDER.length;
    const index = SWIPE_ORDER.indexOf(currentModule);
    const goNext = (direction === 'left') === SWIPE_LEFT_IS_NEXT;
    const target = SWIPE_ORDER[(index + (goNext ? 1 : -1) + count) % count];

    openModule(target, direction);
  }
};
