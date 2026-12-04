/*
 * Records how the front end is used, sending it only to the application's own
 * back end, which writes each event as a line of its log.
 *
 * It records pages, actions, how long a page took to load, and errors. A visit
 * is linked only by a random id that changes each visit. It names no one: no
 * name, email, typed text, query string or cookie is sent.
 *
 * The plugin adds it to the built index.html, bundled under a hashed name. The
 * path and the file avoid words that ad blockers stop.
 */

/** Path of the back end's endpoint. */
export const ALIVE_PATH = '/api/alive';

/** Most events sent at once, as the back end takes no more. */
export const MOST_EVENTS = 50;

/** Longest an event waits before it is sent. */
const WAIT_MS = 5000;

/** Events gathered before sending sooner. */
const BATCH = 20;

/**
 * Obtains the path of an address, without its query string or fragment,
 * which may hold personal details.
 *
 * @param {string} address Address, relative to the page.
 * @returns {string | undefined} Path, or undefined if another site's.
 */
export function pathOf(address) {
  try {
    const url = new URL(address, location.href);
    return url.origin === location.origin ? url.pathname.substring(0, 200) : undefined;
  } catch {
    return undefined;
  }
}

/**
 * Names the element acted on, never by text the person typed or the page
 * shows, which may be personal. Its data-action names it, then a link's path,
 * then its id, then its kind.
 *
 * @param {Element} element Element clicked.
 * @returns {string} Name of the action.
 */
export function actionOf(element) {
  const named = element.getAttribute('data-action');
  if (named) {
    return named.substring(0, 80);
  }
  const kind = element.tagName.toLowerCase();
  if (kind === 'a' && element.hasAttribute('href')) {
    const path = pathOf(element.getAttribute('href'));
    return path ? 'link ' + path.substring(0, 75) : 'link';
  }
  return element.id ? (kind + '#' + element.id).substring(0, 80) : kind;
}

/**
 * Starts recording.
 *
 * @param {{ path?: string }} [options] Options.
 */
export function start(options = {}) {
  if (typeof window === 'undefined' || window.__officecloudAlive) {
    return;
  }
  window.__officecloudAlive = true;
  const endpoint = options.path ?? ALIVE_PATH;
  const visit = visitId();
  let queue = [];
  let timer;

  const send = (events, leaving) => {
    const body = JSON.stringify({ visit, events });
    hash(body)
      .then((sha256) =>
        fetch(endpoint, {
          method: 'POST',
          // CloudFront signs requests to Lambda, which needs the body's hash
          headers: { 'content-type': 'application/json', 'x-amz-content-sha256': sha256 },
          body,
          credentials: 'same-origin',
          keepalive: leaving
        })
      )
      .catch(() => {
        // Recording never gets in the way of using the application
      });
  };

  const flush = (leaving = false) => {
    clearTimeout(timer);
    timer = undefined;
    while (queue.length > 0) {
      send(queue.splice(0, MOST_EVENTS), leaving);
    }
  };

  const add = (event) => {
    queue.push({ path: location.pathname.substring(0, 200), ...event });
    if (queue.length >= BATCH) {
      flush();
    } else if (timer === undefined) {
      timer = setTimeout(flush, WAIT_MS);
    }
  };

  // Pages, including those the front end routes to itself
  let page;
  const visited = () => {
    if (location.pathname !== page) {
      page = location.pathname;
      add({ type: 'page' });
    }
  };
  for (const method of ['pushState', 'replaceState']) {
    const original = history[method];
    history[method] = function (...args) {
      const result = original.apply(this, args);
      visited();
      return result;
    };
  }
  addEventListener('popstate', visited);
  visited();

  // Actions, recorded before any page they lead to
  document.addEventListener(
    'click',
    (event) => {
      const element =
        event.target instanceof Element &&
        event.target.closest('[data-action], button, a, [role="button"], input[type="submit"]');
      if (element) {
        add({ type: 'action', target: actionOf(element) });
      }
    },
    true
  );

  // How long the page took to load
  const loaded = () => {
    const navigation = performance.getEntriesByType?.('navigation')?.[0];
    if (navigation && navigation.loadEventEnd > 0) {
      add({ type: 'timing', name: 'load', ms: Math.round(navigation.loadEventEnd) });
    }
  };
  if (document.readyState === 'complete') {
    setTimeout(loaded);
  } else {
    addEventListener('load', () => setTimeout(loaded));
  }

  // Errors the front end did not handle
  addEventListener('error', (event) => add({ type: 'error', message: String(event.message ?? 'error') }));
  addEventListener('unhandledrejection', (event) =>
    add({ type: 'error', message: String(event.reason?.message ?? event.reason ?? 'rejected') })
  );

  // Send what is left when the person leaves
  addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden') {
      flush(true);
    }
  });
  addEventListener('pagehide', () => flush(true));
}

/**
 * Obtains the visit's random id, kept only while the tab is open.
 */
function visitId() {
  const key = 'officecloud.visit';
  try {
    let id = sessionStorage.getItem(key);
    if (!id) {
      id = randomId();
      sessionStorage.setItem(key, id);
    }
    return id;
  } catch {
    return randomId();
  }
}

function randomId() {
  if (globalThis.crypto?.randomUUID) {
    return crypto.randomUUID();
  }
  return Array.from({ length: 32 }, () => Math.floor(Math.random() * 16).toString(16)).join('');
}

/**
 * Obtains the SHA 256 of the body, in hex.
 */
async function hash(body) {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(body));
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, '0')).join('');
}
