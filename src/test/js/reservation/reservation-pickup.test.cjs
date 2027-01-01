const { test } = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const source = fs.readFileSync('src/main/resources/static/js/cake/reservation/reservation-pickup.js', 'utf8');
// 테스트 안의 현재 시각을 고정한다. (실행 시각·자정 경계와 무관하게 동작 확인)
function fixedDate(now) {
    return class extends Date {
        constructor(...args) { if (args.length) super(...args); else super(now.getTime()); }
        static now() { return now.getTime(); }
    };
}
function page({ status = 'RESERVED', response = 204, token = async () => 'token', fetcher, reason = 'MISTAKE', autoSelect = true, cakeSize = '2', resDate, resTime, ready = false, now, pickupChoice = 'confirm', info = {} } = {}) {
    let click;
    let settle;
    const card = { dataset: { readyReservationIds: "" } };
    const calls = [];
    const refreshes = [];
    const feedback = { hidden: true, dataset: {} };
    let timer;
    let interval;
    const label = { textContent: 'original' };
    const classes = (initial = []) => {
        const names = new Set(initial);
        return { toggle(name, force) { const on = force === undefined ? !names.has(name) : force; if (on) names.add(name); else names.delete(name); return on; }, contains: name => names.has(name) };
    };
    const summary = { classList: classes() };
    const button = { disabled: false, dataset: { pickupUrl: '/api/reservations/pickup/7', cancelUrl: '/api/reservations/pickup-cancel/7' }, classList: classes(ready ? ['production-ready-btn'] : []), closest: () => row, querySelector: () => label };
    const row = { dataset: { reservationId: '7', status, cakeSize, ...(resDate ? { resDate } : {}), ...(resTime ? { resTime } : {}) }, querySelector: s => s === '[data-pickup-label]' ? label : s === '[data-reservation-pickup]' ? button : s === '[data-reservation-summary]' ? summary : s === '[data-pickup-info]' ? pickupInfo : s === '[data-detail-paid]' ? detailPaid : s === '[data-last-checked]' ? lastChecked : null };
    const pickupInfo = { dataset: { summary: '11:00 딸기', size: '2호', contact: '010-0000-0571', note: '', paid: 'true', ...info } };
    const lastChecked = { hidden: true };
    const detailPaid = { hidden: status === 'RESERVED' };
    // 결제 확인·픽업 창
    const pickupListeners = new Map();
    const pickupParts = Object.fromEntries(['title', 'size', 'contact', 'memo', 'note', 'paid'].map(name => [name, { hidden: false, textContent: '', classList: classes() }]));
    const pickupButtons = [{ disabled: false }, { disabled: false }];
    const pickupDialog = {
        open: false,
        querySelector: selector => pickupParts[selector.slice('[data-pickup-dialog-'.length, -1)],
        querySelectorAll: () => pickupButtons,
        addEventListener: (name, fn) => { pickupListeners.set(name, fn); },
        removeEventListener: (name, fn) => { if (pickupListeners.get(name) === fn) pickupListeners.delete(name); },
        showModal() { this.open = true; if (pickupChoice) queueMicrotask(() => press(pickupChoice)); },
        close() { this.open = false; pickupListeners.get('close')?.(); }
    };
    function press(action) {
        pickupListeners.get('click')?.({ target: { closest: selector => selector === '[data-pickup-' + action + ']' ? {} : null } });
    }
    const listeners = new Map();
    const options = ['MISTAKE', 'RETURNED'].map(reason => ({ dataset: { cancelReason: reason }, disabled: false }));
    const dismiss = { disabled: false };
    const dialog = {
        open: false,
        querySelectorAll: () => [...options, dismiss],
        addEventListener: (name, fn) => { listeners.set(name, fn); },
        removeEventListener: (name, fn) => { if (listeners.get(name) === fn) listeners.delete(name); },
        showModal() { this.open = true; if (autoSelect) queueMicrotask(() => choose(reason)); },
        close() { this.open = false; listeners.get('close')?.(); }
    };
    function choose(reason) {
        const option = options.find(button => button.dataset.cancelReason === reason);
        listeners.get('click')?.({ target: { closest: selector => selector === '[data-cancel-reason]' ? option : reason === null ? dismiss : null } });
    }
    let renderedRow = row;
    vm.runInNewContext(source, {
        document: { addEventListener: (name, fn) => { if (name === 'click') click = fn; if (name === 'htmx:afterSettle') settle = fn; }, querySelector: selector => selector === '[data-ready-reservation-ids]' ? card : selector === '[data-pickup-cancel-dialog]' ? dialog : selector === '[data-pickup-dialog]' ? pickupDialog : feedback, querySelectorAll: () => [renderedRow], getElementById: () => renderedRow },
        URLSearchParams,
        ...(now ? { Date: fixedDate(now) } : {}),
        setTimeout: fn => { timer = fn; return 1; }, clearTimeout: () => { timer = null; }, setInterval: fn => { interval = fn; return 2; },
        window: { htmx: { trigger: (target, event) => refreshes.push(event) } }, ensureToken: token, clearToken() {},
        fetch: async (...args) => { calls.push(args); return fetcher ? fetcher() : { status: response, headers: { get: () => 'completed' } }; }
    });
    return { click: () => click({ target: { closest: () => button } }), replace: newRow => { renderedRow = newRow; }, settle: ids => { card.dataset.readyReservationIds = ids; settle({ detail: { elt: { matches: () => true } } }); }, calls, refreshes, row, button, summary, feedback, label, dialog, options, choose, pickupDialog, pickupParts, pickupButtons, detailPaid, lastChecked, press, lateClose: () => pickupListeners.get('close')?.(), expire: () => timer?.(), tick: () => interval?.() };
}
test('RESERVED requests pickup and updates only after 204', async () => {
    const p = page(); await p.click();
    assert.equal(p.calls[0][0], '/api/reservations/pickup/7');
    assert.equal(p.calls[0][1].headers.Authorization, 'Bearer token');
    assert.equal(p.row.dataset.status, 'PICKED_UP');
    assert.equal(p.label.textContent, '픽업 완료');
});
test('결제확인_클릭시_창만_뜨고_픽업_요청은_보내지_않는다', async () => {
    // given
    const p = page({ pickupChoice: null });
    // when
    p.click(); await new Promise(setImmediate);
    // then
    assert.equal(p.pickupDialog.open, true);
    assert.equal(p.calls.length, 0);
});
test('창에서_픽업완료_클릭시_요청을_한_번_보내고_창을_닫는다', async () => {
    // given
    const p = page({ pickupChoice: null });
    const pending = p.click();
    // when
    p.press('confirm'); p.press('confirm'); await pending;
    // then
    assert.equal(p.calls.length, 1);
    assert.equal(p.row.dataset.status, 'PICKED_UP');
    assert.equal(p.detailPaid.hidden, false);
    assert.equal(p.pickupDialog.open, false);
});
test('창닫기_클릭시_요청_없이_바로_닫히고_방금확인을_표시한다', async () => {
    // given
    const p = page({ pickupChoice: null });
    const pending = p.click();
    // when
    p.press('dismiss'); await pending;
    // then
    assert.equal(p.calls.length, 0);
    assert.equal(p.row.dataset.status, 'RESERVED');
    assert.equal(p.pickupDialog.open, false);
    assert.equal(p.button.disabled, false);
    assert.equal(p.lastChecked.hidden, false);
});
test('픽업완료시_방금확인_표시가_사라진다', async () => {
    // given
    const p = page();
    // when
    await p.click();
    // then
    assert.equal(p.lastChecked.hidden, true);
});
test('목록이_다시_그려져도_방금확인_표시를_유지한다', async () => {
    // given
    const p = page({ pickupChoice: 'dismiss' }); await p.click();
    const redrawn = page(); p.replace(redrawn.row);
    // when
    p.settle('');
    // then
    assert.equal(redrawn.lastChecked.hidden, false);
});
test('방금_열어본_예약이_아니면_방금확인을_표시하지_않는다', async () => {
    // given
    const p = page({ pickupChoice: 'dismiss' }); await p.click();
    // when
    const other = page(); other.row.dataset.reservationId = '8'; p.replace(other.row);
    p.settle('');
    // then
    assert.equal(other.lastChecked.hidden, true);
});
test('메모가_없고_미결제면_메모를_숨기고_결제X를_표시한다', async () => {
    // given
    const p = page({ pickupChoice: null, info: { note: '  ', paid: 'false' } });
    // when
    p.click();
    // then
    assert.equal(p.pickupParts.memo.hidden, true);
    assert.equal(p.pickupParts.paid.textContent, '결 X');
    assert.equal(p.pickupParts.paid.classList.contains('is-unpaid'), true);
});
test('메모가_있고_결제했으면_메모와_결제O를_표시한다', async () => {
    // given
    const p = page({ pickupChoice: null, info: { note: '문구 초콜릿' } });
    // when
    p.click();
    // then
    assert.equal(p.pickupParts.title.textContent, '11:00 딸기');
    assert.equal(p.pickupParts.size.textContent, '2호');
    assert.equal(p.pickupParts.size.classList.contains('size-one'), false);
    assert.equal(p.pickupParts.contact.textContent, '010-0000-0571');
    assert.equal(p.pickupParts.memo.hidden, false);
    assert.equal(p.pickupParts.note.textContent, '문구 초콜릿');
    assert.equal(p.pickupParts.paid.textContent, '결 O');
});
test('창이_다시_열린_뒤_늦은_닫힘_알림이_와도_창을_유지한다', async () => {
    // given
    const p = page({ pickupChoice: null });
    p.click();
    // when
    p.lateClose(); await new Promise(setImmediate);
    // then
    assert.equal(p.pickupDialog.open, true);
});
test('픽업취소시_상세행의_결제를_다시_숨긴다', async () => {
    // given
    const p = page({ status: 'PICKED_UP' });
    assert.equal(p.detailPaid.hidden, false);
    // when
    await p.click();
    // then
    assert.equal(p.detailPaid.hidden, true);
});
test('PICKED_UP requests cancellation', async () => {
    const p = page({ status: 'PICKED_UP' }); await p.click();
    assert.equal(p.calls[0][0], '/api/reservations/pickup-cancel/7');
    assert.equal(p.row.dataset.status, 'RESERVED');
});
for (const response of [200, 400, 401, 403, 404, 409, 500]) test(`${response} preserves row and never retries`, async () => {
    const p = page({ response }); await p.click();
    assert.equal(p.row.dataset.status, 'RESERVED'); assert.equal(p.calls.length, 1); assert.equal(p.button.disabled, false);
});
test('locks during token preparation and prevents duplicate requests', async () => {
    let release; const token = new Promise(resolve => { release = resolve; });
    const p = page({ token: () => token }); const first = p.click();
    assert.equal(p.button.disabled, true); await p.click(); assert.equal(p.calls.length, 0);
    release('new-token'); await first; assert.equal(p.calls.length, 1); assert.equal(p.button.disabled, false);
});
test('token issuance failure does not send mutation', async () => {
    const p = page({ token: async () => { throw Error(); } }); await p.click(); assert.equal(p.calls.length, 0);
});
test('network error preserves row and reports uncertain outcome', async () => {
    const p = page({ fetcher: () => { throw Error(); } }); await p.click();
    assert.equal(p.row.dataset.status, 'RESERVED'); assert.match(p.feedback.textContent, /새로고침/); assert.equal(p.calls.length, 1);
});

test('response updates the row replaced by search while request was pending', async () => {
    let release; const response = new Promise(resolve => { release = resolve; });
    const p = page({ fetcher: () => response });
    const first = p.click(); await new Promise(setImmediate);
    const replacement = page(); p.replace(replacement.row);
    release({ status: 204, headers: { get: () => 'completed' } }); await first;
    assert.equal(replacement.row.dataset.status, 'PICKED_UP');
    assert.equal(replacement.label.textContent, '픽업 완료');
});

test('success toast disappears after timeout', async () => {
    const p = page(); await p.click();
    assert.equal(p.feedback.hidden, false); assert.equal(p.feedback.dataset.kind, 'success');
    p.expire(); assert.equal(p.feedback.hidden, true);
});
test('failure toast stays visible for checking the result', async () => {
    const p = page({ response: 500 }); await p.click(); p.expire();
    assert.equal(p.feedback.hidden, false); assert.equal(p.feedback.dataset.kind, 'error');
});

test('return selection sends RETURNED reason', async () => {
    const p = page({ status: 'PICKED_UP', reason: 'RETURNED' }); await p.click();
    assert.equal(p.calls[0][1].body.get('cancelReason'), 'RETURNED');
});
test('mistake selection sends MISTAKE reason', async () => {
    const p = page({ status: 'PICKED_UP' }); await p.click();
    assert.equal(p.calls[0][1].body.get('cancelReason'), 'MISTAKE');
});
test('closing the choice dialog sends no request', async () => {
    const p = page({ status: 'PICKED_UP', autoSelect: false });
    const pending = p.click(); assert.equal(p.dialog.open, true); assert.equal(p.calls.length, 0);
    p.choose(null); await pending;
    assert.equal(p.calls.length, 0); assert.equal(p.button.disabled, false); assert.equal(p.dialog.open, false);
});
test('choices remain disabled during cancellation request', async () => {
    let release; const response = new Promise(resolve => { release = resolve; });
    const p = page({ status: 'PICKED_UP', fetcher: () => response });
    const pending = p.click(); await Promise.resolve(); await Promise.resolve(); await Promise.resolve();
    assert.equal(p.options.every(option => option.disabled), true); await p.click(); assert.equal(p.calls.length, 1);
    release({ status: 204, headers: { get: () => 'completed' } }); await pending;
    assert.equal(p.dialog.open, false);
});
test('failed cancellation preserves pickup state', async () => {
    const p = page({ status: 'PICKED_UP', response: 409 }); await p.click();
    assert.equal(p.row.dataset.status, 'PICKED_UP'); assert.equal(p.calls.length, 1);
});

test('successful pickup refreshes production cards once', async () => {
    const p = page(); await p.click();
    assert.deepEqual(p.refreshes, ['productionStatusChanged']);
});
test('successful cancellation refreshes production cards once', async () => {
    const p = page({ status: 'PICKED_UP' }); await p.click();
    assert.deepEqual(p.refreshes, ['productionStatusChanged']);
});
test('failed mutation does not refresh production cards', async () => {
    const p = page({ response: 409 }); await p.click(); assert.deepEqual(p.refreshes, []);
});

test('refreshed card allocation updates reserved row label to ready and back', () => {
    const p = page(); p.settle('7'); assert.equal(p.label.textContent, '제작 완료');
    p.settle('8'); assert.equal(p.label.textContent, '제작 필요');
});
test('refreshed card allocation updates size one reserved row label like size two', () => {
    const p = page({ cakeSize: '1' }); p.settle('7'); assert.equal(p.label.textContent, '제작 완료');
    p.settle('8'); assert.equal(p.label.textContent, '제작 필요');
});
test('refreshed stock never changes picked up label to ready', () => {
    const p = page({ status: 'PICKED_UP' }); p.settle('7'); assert.equal(p.label.textContent, '픽업 완료');
});

// 현재 시각을 오늘 오전 11:00으로 고정하고, 픽업 시간을 HH:mm으로 지정한다.
const ELEVEN = (() => { const at = new Date(); at.setHours(11, 0, 0, 0); return at; })();
const TODAY = (() => { const pad = value => String(value).padStart(2, '0'); return ELEVEN.getFullYear() + '-' + pad(ELEVEN.getMonth() + 1) + '-' + pad(ELEVEN.getDate()); })();
function pickupAt(resTime) { return { now: ELEVEN, resDate: TODAY, resTime }; }
test('production-needed row is highlighted from 30 minutes before pickup', () => {
    assert.equal(page(pickupAt('11:20')).summary.classList.contains('due-soon'), true);
    assert.equal(page(pickupAt('10:50')).summary.classList.contains('due-soon'), true);
});
test('row more than 30 minutes before pickup is not highlighted', () => {
    assert.equal(page(pickupAt('11:31')).summary.classList.contains('due-soon'), false);
    assert.equal(page(pickupAt('11:30')).summary.classList.contains('due-soon'), true);
});
test('reservation on another day is not highlighted', () => {
    assert.equal(page({ ...pickupAt('11:10'), resDate: '2000-01-01' }).summary.classList.contains('due-soon'), false);
});
test('production-ready or picked-up rows are not highlighted', () => {
    assert.equal(page({ ...pickupAt('11:10'), ready: true }).summary.classList.contains('due-soon'), false);
    assert.equal(page({ ...pickupAt('11:10'), status: 'PICKED_UP' }).summary.classList.contains('due-soon'), false);
});
test('highlight clears after pickup and when stock allocation makes the row ready', async () => {
    const picked = page(pickupAt('11:10'));
    await picked.click();
    assert.equal(picked.summary.classList.contains('due-soon'), false);
    const allocated = page(pickupAt('11:10'));
    allocated.settle('7');
    assert.equal(allocated.summary.classList.contains('due-soon'), false);
    allocated.settle('8');
    assert.equal(allocated.summary.classList.contains('due-soon'), true);
});
test('highlight is rechecked periodically as time passes', () => {
    const p = page(pickupAt('11:10'));
    p.summary.classList.toggle('due-soon', false);
    p.tick();
    assert.equal(p.summary.classList.contains('due-soon'), true);
});
test('1호 예약의 결제 확인 창에만 호수에 동그라미를 친다', async () => {
    const p = page({ cakeSize: '1', info: { size: '1호' } }); await p.click();
    assert.equal(p.pickupParts.size.textContent, '1호');
    assert.equal(p.pickupParts.size.classList.contains('size-one'), true);
});
