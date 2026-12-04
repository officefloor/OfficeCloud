import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { test } from 'node:test';

/**
 * Stands in for the browser, with what alive.js uses.
 */
function browser() {
  const sent = [];
  const window = new EventTarget();
  const document = new EventTarget();
  document.readyState = 'loading';
  document.visibilityState = 'visible';
  const location = new URL('https://shop.example.com/products?email=someone@example.com#top');
  const history = {
    pushState(state, title, address) {
      const url = new URL(address, location.href);
      location.pathname = url.pathname;
      location.search = url.search;
    },
    replaceState(state, title, address) {
      this.pushState(state, title, address);
    }
  };
  const storage = new Map();
  Object.assign(globalThis, {
    window,
    document,
    location,
    history,
    addEventListener: window.addEventListener.bind(window),
    sessionStorage: { getItem: (key) => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value) },
    performance: { getEntriesByType: () => [{ loadEventEnd: 812.4 }] },
    fetch: async (path, init) => {
      sent.push({ path, init, body: JSON.parse(init.body) });
      return { ok: true };
    }
  });
  return { window, document, sent, events: () => sent.flatMap((request) => request.body.events) };
}

class Element {
  constructor(tagName, attributes = {}, parent) {
    this.tagName = tagName.toUpperCase();
    this.attributes = attributes;
    this.id = attributes.id ?? '';
    this.parent = parent;
  }
  getAttribute(name) {
    return this.attributes[name] ?? null;
  }
  hasAttribute(name) {
    return name in this.attributes;
  }
  closest() {
    // Clickable when a button, link or named, else its parent
    if (['BUTTON', 'A'].includes(this.tagName) || this.hasAttribute('data-action')) {
      return this;
    }
    return this.parent ? this.parent.closest() : null;
  }
}

function click(document, target) {
  const event = new Event('click');
  Object.defineProperty(event, 'target', { value: target });
  document.dispatchEvent(event);
}

const settle = () => new Promise((resolve) => setTimeout(resolve, 20));

test('records pages, actions, the load and errors, naming no one', async () => {
  globalThis.Element = Element;
  const { window, document, sent, events } = browser();
  const { start } = await import('../alive.js?records');
  start();

  // Pages the front end routes to itself
  history.pushState({}, '', '/products/42?name=Someone');
  history.pushState({}, '', '/products/42');

  // Actions, by name, path or kind, never by their text
  click(document, new Element('button', { 'data-action': 'add to cart' }));
  click(document, new Element('a', { href: '/checkout?coupon=PERSONAL' }));
  click(document, new Element('a', { href: 'https://elsewhere.example.com/page' }));
  click(document, new Element('span', {}, new Element('button', { id: 'save' })));
  click(document, new Element('div'));

  // Loaded, and an error
  document.readyState = 'complete';
  window.dispatchEvent(new Event('load'));
  await settle();
  const error = new Event('error');
  error.message = 'Cannot read properties of undefined';
  window.dispatchEvent(error);

  // Sent when the person leaves
  document.visibilityState = 'hidden';
  window.dispatchEvent(new Event('visibilitychange'));
  await settle();

  assert.deepEqual(events(), [
    { path: '/products', type: 'page' },
    { path: '/products/42', type: 'page' },
    { path: '/products/42', type: 'action', target: 'add to cart' },
    { path: '/products/42', type: 'action', target: 'link /checkout' },
    { path: '/products/42', type: 'action', target: 'link' },
    { path: '/products/42', type: 'action', target: 'button#save' },
    { path: '/products/42', type: 'timing', name: 'load', ms: 812 },
    { path: '/products/42', type: 'error', message: 'Cannot read properties of undefined' }
  ]);
  assert.ok(!JSON.stringify(sent).includes('someone@example.com'), 'No query string');
  assert.ok(!JSON.stringify(sent).includes('PERSONAL'), "No link's query string");

  // Each request to the back end, signed for CloudFront to Lambda
  const request = sent[0];
  assert.equal(request.path, '/api/alive');
  assert.equal(request.init.method, 'POST');
  assert.equal(request.init.keepalive, true, 'Sent as the page closes');
  assert.equal(request.init.headers['x-amz-content-sha256'], createHash('sha256').update(request.init.body).digest('hex'));
  assert.match(request.body.visit, /^[0-9a-f-]{32,36}$/, 'Random id of the visit');
  assert.ok(sent.every((each) => each.body.visit === request.body.visit), 'One visit');
});

test('sends in batches the back end takes', async () => {
  globalThis.Element = Element;
  const { document, sent } = browser();
  const { start, MOST_EVENTS } = await import('../alive.js?batches');
  start({ path: '/api/here' });
  for (let i = 0; i < 45; i++) {
    click(document, new Element('button', { 'data-action': 'step ' + i }));
  }
  await settle();
  assert.ok(sent.length >= 2, 'Sent without waiting once many');
  assert.ok(sent.every((request) => request.body.events.length <= MOST_EVENTS));
  assert.ok(sent.every((request) => request.path === '/api/here'));
});
