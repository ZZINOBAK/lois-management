const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const source = name => fs.readFileSync('src/main/resources/static/js/' + name, 'utf8');
const sample = [
    { cakeId: 7, cakeFlavor: '가나슈', cakeSize: 2, stockQuantity: 3 },
    { cakeId: 8, cakeFlavor: '모카', cakeSize: 1, stockQuantity: 9 },
    { cakeId: 9, cakeFlavor: '커스텀', cakeSize: 2, stockQuantity: 0 },
    { cakeId: 7, cakeFlavor: '가나슈', cakeSize: 1, stockQuantity: 0 }
];
function page({ get = async () => ({ status: 200, json: async () => sample }), post = async () => ({ status: 204 }) } = {}) {
    const calls = [], feedback = [], triggers = [];
    let panelClick, sseChanged;
    function node(tag) {
        return { tag, dataset: {}, children: [], disabled: false, attributes: {},
            append(...items) { this.children.push(...items); },
            replaceChildren(fragment) { this.children = fragment.children; },
            setAttribute(name, value) { this.attributes[name] = value; },
            closest() { return this.dataset.stockAction ? this : null; }
        };
    }
    const items = node('items'), status = node('status');
    const descendants = node => node.children.flatMap(child => [child, ...descendants(child)]);
    const buttons = () => descendants(items).filter(node => node.dataset.stockAction);
    const sizeButtons = ['1', '2'].map(size => ({ dataset: { stockSize: size }, disabled: false,
        attributes: { 'aria-pressed': String(size === '2') }, setAttribute(name, value) { this.attributes[name] = value; },
        closest() { return this; } }));
    const panel = {
        hidden: false, dataset: { needsUrl: '/cake-production/production-needs', produceUrl: '/cake-stocks/produce', cancelUrl: '/cake-stocks/produce-cancel' },
        querySelector: selector => selector === '[data-stock-panel-items]' ? items : status,
        querySelectorAll: selector => selector === '[data-stock-size]' ? sizeButtons : buttons(),
        contains: button => buttons().includes(button),
        addEventListener(name, fn) { panelClick = fn; }
    };
    const document = {
        querySelector(selector) {
            if (selector === '[data-stock-panel]') return panel;
            if (selector === 'meta[name="_csrf"]') return { content: 'csrf' };
            if (selector === 'meta[name="_csrf_header"]') return { content: 'X-CSRF-TOKEN' };
        },
        createElement: node, createDocumentFragment: () => node('fragment'),
        addEventListener(name, fn) { if (name === 'sse:changed') sseChanged = fn; }, dispatchEvent: event => feedback.push(event.detail),
        body: { addEventListener() {} }
    };
    const context = vm.createContext({ document, window: { htmx: { trigger: (target, event) => triggers.push(event) } },
        CustomEvent: class { constructor(name, options) { this.detail = options.detail; } },
        Headers, URLSearchParams,
        fetch: async (url, options) => { calls.push({ url, options }); return options.method === 'GET' ? get() : post(); }
    });
    vm.runInContext(source('/auth/auth-common.js'), context);
    vm.runInContext(source('/cake/reservation/reservation-stock-panel.js'), context);
    return { panel, items, status, calls, feedback, triggers, buttons, sizeButtons,
        // 페이지를 열 때 시작된 조회가 끝날 때까지 기다린다.
        loaded: () => new Promise(resolve => setImmediate(resolve)), click: button => panelClick({ target: button }),
        sse: () => sseChanged() };
}
test('loads stock as soon as the page opens', async () => {
    const p = page(); assert.equal(p.calls.length, 1);
    await p.loaded(); assert.equal(p.panel.hidden, false);
    assert.equal(p.calls[0].options.cache, 'no-store'); assert.equal(p.items.children.length, 2);
    assert.equal(p.buttons().length, 4); assert.equal(p.items.children[0].children[1].children[1].textContent, 3);
});
for (const action of ['produce', 'cancel']) test(action + ' posts size two with session CSRF and refreshes cards and stock', async () => {
    const p = page(); await p.loaded();
    const button = p.buttons().find(button => button.dataset.stockAction === action); await p.click(button);
    const request = p.calls.find(call => call.options.method === 'POST');
    assert.equal(request.url, action === 'produce' ? '/cake-stocks/produce' : '/cake-stocks/produce-cancel');
    assert.equal(request.options.body.get('cake_id'), '7'); assert.equal(request.options.body.get('cake_size'), '2');
    assert.equal(request.options.headers.get('X-CSRF-TOKEN'), 'csrf'); assert.equal(request.options.credentials, 'same-origin');
    assert.equal(p.calls.filter(call => call.options.method === 'GET').length, 2);
    assert.deepEqual(p.triggers, ['productionStatusChanged']); assert.equal(p.feedback[0].success, true);
});
test('custom cake can be produced like any other flavor', async () => {
    const p = page(); await p.loaded();
    await p.click(p.buttons().find(button => button.dataset.cakeId === '9' && button.dataset.stockAction === 'produce'));
    const request = p.calls.find(call => call.options.method === 'POST');
    assert.equal(request.url, '/cake-stocks/produce'); assert.equal(request.options.body.get('cake_id'), '9');
});
test('pending write blocks repeated and different stock buttons', async () => {
    let resolve;
    const p = page({ post: () => new Promise(done => { resolve = done; }) }); await p.loaded();
    const first = p.click(p.buttons()[0]); await p.click(p.buttons()[1]);
    assert.equal(p.calls.filter(call => call.options.method === 'POST').length, 1);
    assert.ok(p.buttons().every(button => button.disabled));
    resolve({ status: 204 }); await first; assert.ok(p.buttons().every(button => !button.disabled));
});
for (const response of [200, 400, 401, 403, 409, 500]) test(response + ' does not retry mutation or refresh cards', async () => {
    const p = page({ post: async () => ({ status: response }) }); await p.loaded(); await p.click(p.buttons()[0]);
    assert.equal(p.calls.filter(call => call.options.method === 'POST').length, 1); assert.equal(p.triggers.length, 0);
    assert.equal(p.feedback[0].success, false);
});
test('network failure reports uncertain result without retry', async () => {
    const p = page({ post: async () => { throw Error(); } }); await p.loaded(); await p.click(p.buttons()[0]);
    assert.match(p.feedback[0].message, /새로고침/); assert.equal(p.calls.filter(call => call.options.method === 'POST').length, 1);
});
test('failed lookup prevents writes and asks for a refresh', async () => {
    const p = page({ get: async () => ({ status: 500 }) }); await p.loaded();
    assert.match(p.status.textContent, /새로고침/); assert.equal(p.buttons().length, 0);
});
test('successful write with failed stock refresh keeps controls disabled', async () => {
    let count = 0;
    const p = page({ get: async () => ++count === 1 ? { status: 200, json: async () => sample } : { status: 500 } });
    await p.loaded(); await p.click(p.buttons()[0]);
    assert.deepEqual(p.triggers, ['productionStatusChanged']); assert.ok(p.buttons().every(button => button.disabled));
    assert.equal(p.feedback.at(-1).success, false);
});
test('sse change reloads an open panel', async () => {
    const p = page(); await p.loaded(); await p.sse();
    assert.equal(p.calls.filter(call => call.options.method === 'GET').length, 2); assert.equal(p.items.children.length, 2);
});
test('sse change during a write waits for the write refresh only', async () => {
    let resolve;
    const p = page({ post: () => new Promise(done => { resolve = done; }) }); await p.loaded();
    const pending = p.click(p.buttons()[0]); await p.sse();
    assert.equal(p.calls.filter(call => call.options.method === 'GET').length, 1);
    resolve({ status: 204 }); await pending;
    assert.equal(p.calls.filter(call => call.options.method === 'GET').length, 2);
});

const flavors = p => p.items.children.map(card => card.children[0].textContent);
const pressed = p => p.sizeButtons.filter(button => button.attributes['aria-pressed'] === 'true').map(button => button.dataset.stockSize);
test('opens on size two by default and sends size two', async () => {
    const p = page();
    await p.loaded();
    assert.deepEqual(pressed(p), ['2']);
    assert.deepEqual(flavors(p), ['가나슈', '커스텀']);
    await p.click(p.buttons().find(button => button.dataset.stockAction === 'produce'));
    assert.equal(p.calls.find(call => call.options.method === 'POST').options.body.get('cake_size'), '2');
});
test('size one shows every size one flavor including zero stock without refetching', async () => {
    const p = page();
    await p.loaded();
    const reads = p.calls.length;
    await p.click(p.sizeButtons[0]);
    assert.deepEqual(pressed(p), ['1']);
    assert.deepEqual(flavors(p), ['모카', '가나슈']);
    assert.equal(p.items.children[1].children[1].children[1].textContent, 0);
    assert.equal(p.calls.length, reads);
});
test('size one stock buttons send size one and mention it in feedback', async () => {
    const p = page();
    await p.loaded();
    await p.click(p.sizeButtons[0]);
    const produce = p.buttons().find(button => button.dataset.stockAction === 'produce');
    assert.equal(produce.attributes['aria-label'], '모카 1호 1개 제작 완료');
    await p.click(produce);
    assert.equal(p.calls.find(call => call.options.method === 'POST').options.body.get('cake_size'), '1');
    assert.match(p.feedback.at(-1).message, /모카 1호 1개 제작 완료/);
});
test('size cannot change while a stock write is pending', async () => {
    let resolve;
    const p = page({ post: () => new Promise(done => { resolve = done; }) });
    await p.loaded();
    const write = p.click(p.buttons().find(button => button.dataset.stockAction === 'produce'));
    assert.ok(p.sizeButtons.every(button => button.disabled));
    await p.click(p.sizeButtons[0]);
    assert.deepEqual(pressed(p), ['2']);
    resolve({ status: 204 });
    await write;
    assert.equal(p.calls.filter(call => call.options.method === 'POST')[0].options.body.get('cake_size'), '2');
});
