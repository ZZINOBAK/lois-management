(() => {
    const panel = document.querySelector('[data-stock-panel]');
    if (!panel) return;
    const items = panel.querySelector('[data-stock-panel-items]');
    const extraItems = document.querySelector('[data-extra-stock-items]');
    const todayReservations = document.querySelector('[data-today-reservations]');
    const status = panel.querySelector('[data-stock-panel-status]');
    const sizeButtons = [...panel.querySelectorAll('[data-stock-size]')];
    let generation = 0;
    let writing = false;
    let loaded = false;
    // 선택된 호수. 새로고침 시 항상 2호로 시작한다.
    let selectedSize = '2';
    let latestNeeds = [];
    function notify(message, success = false) {
        document.dispatchEvent(new CustomEvent('reservation:feedback', { detail: { message, success } }));
    }
    function disableButtons(disabled) {
        panel.querySelectorAll('[data-stock-action]').forEach(button => { button.disabled = disabled; });
        // 불러오는 중·처리 중에는 호수도 바꿀 수 없다.
        sizeButtons.forEach(button => { button.disabled = disabled; });
    }
    function renderSizeButtons() {
        sizeButtons.forEach(button => button.setAttribute('aria-pressed', String(button.dataset.stockSize === selectedSize)));
    }
    function render(needs) {
        latestNeeds = needs;
        const fragment = document.createDocumentFragment();
        // 선택한 호수의 맛 전체 재고를 보여 준다. (오늘 예약 여부와 무관)
        for (const need of needs.filter(need => String(need.cakeSize) === selectedSize)) {
            const card = document.createElement('div');
            card.className = 'reservation-stock-item';
            card.dataset.flavor = need.cakeFlavor;
            const name = document.createElement('strong');
            name.textContent = need.cakeFlavor;
            card.append(name);
            const controls = document.createElement('div'); controls.className = 'reservation-stock-controls';
            const count = document.createElement('strong'); count.textContent = need.stockQuantity;
            const createButton = (action, text) => {
                const button = document.createElement('button');
                button.type = 'button'; button.textContent = text;
                button.dataset.stockAction = action; button.dataset.cakeId = String(need.cakeId);
                button.dataset.flavor = need.cakeFlavor;
                button.setAttribute('aria-label', need.cakeFlavor + ' ' + selectedSize + '호 1개 ' + (action === 'produce' ? '제작 완료' : '제작 취소'));
                button.disabled = writing;
                return button;
            };
            controls.append(createButton('cancel', '−'), count, createButton('produce', '+'));
            card.append(controls);
            fragment.append(card);
        }
        items.replaceChildren(fragment);
    }
    // 여분 = 현재 재고 − 아직 픽업하지 않은 오늘 예약. 모자라면 0으로 본다.
    function extraQuantity(need) {
        return Math.max(need.stockQuantity - need.reservationQuantity, 0);
    }
    function createExtraRow(flavor, quantities) {
        const row = document.createElement('tr');
        const name = document.createElement('th');
        name.setAttribute('scope', 'row');
        name.textContent = flavor;
        row.append(name);
        for (const size of ['2', '1']) {
            const quantity = quantities[size] || 0;
            const cell = document.createElement('td');
            cell.textContent = quantity > 0 ? String(quantity) : '-';
            if (quantity > 0) cell.className = 'has-extra';
            row.append(cell);
        }
        return row;
    }
    function createExtraMessageRow(message) {
        const row = document.createElement('tr');
        const cell = document.createElement('td');
        cell.className = 'reservation-extra-stock__empty';
        cell.setAttribute('colspan', '3');
        cell.textContent = message;
        row.append(cell);
        return row;
    }
    // 호수 선택과 무관하게 여분이 있는 맛만 2호·1호를 함께 보여 준다. 수량을 받지 못하면(null) 여분 없음과 구분해 알린다.
    function renderExtra(needs) {
        if (!extraItems) return;
        const quantitiesByFlavor = new Map();
        for (const need of needs || []) {
            const quantities = quantitiesByFlavor.get(need.cakeFlavor) || {};
            quantities[need.cakeSize] = extraQuantity(need);
            quantitiesByFlavor.set(need.cakeFlavor, quantities);
        }
        const rows = [];
        quantitiesByFlavor.forEach((quantities, flavor) => {
            if (Object.values(quantities).some(quantity => quantity > 0)) rows.push(createExtraRow(flavor, quantities));
        });
        if (rows.length === 0) rows.push(createExtraMessageRow(needs ? '여분 없음' : '수량을 확인할 수 없습니다.'));
        extraItems.replaceChildren(...rows);
    }
    function createSummaryRow(className, texts) {
        const row = document.createElement('li');
        row.className = className;
        for (const text of texts) {
            const cell = document.createElement('span');
            cell.textContent = String(text);
            row.append(cell);
        }
        return row;
    }
    function createFlavorSummaryRow(flavor, total, notPickedUp) {
        const row = createSummaryRow('today-reservations__row', [flavor, notPickedUp, total - notPickedUp, total]);
        row.setAttribute('aria-label', flavor + ' 미픽업 ' + notPickedUp + '건, 픽업 ' + (total - notPickedUp) + '건, 총 ' + total + '건');
        row.firstElementChild.className = 'today-reservations__flavor';
        row.firstElementChild.dataset.flavor = flavor;
        return row;
    }
    // 한 호수의 맛별 표. 오늘 예약이 없는 맛은 빼고, 모든 맛에 예약이 없으면 null
    function createSizeSummary(size, needs) {
        const rows = needs
            .filter(need => need.cakeSize === size && need.totalReservationQuantity > 0)
            .map(need => createFlavorSummaryRow(need.cakeFlavor, need.totalReservationQuantity, need.reservationQuantity));
        if (rows.length === 0) return null;
        const head = createSummaryRow('today-reservations__row today-reservations__head', [size + '호', '미픽업', '픽업', '총']);
        head.setAttribute('aria-hidden', 'true');
        const list = document.createElement('ul');
        list.setAttribute('aria-label', size + '호 맛별 예약');
        list.append(head, ...rows);
        const section = document.createElement('li');
        section.className = 'today-reservations__size';
        section.dataset.size = String(size);
        section.append(list);
        return section;
    }
    // 오늘 예약 카드: 위쪽 건수는 1호와 2호를 합친 값, 펼친 표는 호수별 맛 건수. 수량을 받지 못하면(null) "-"로 비운다.
    function renderReservationSummary(needs) {
        if (!todayReservations) return;
        let total = 0;
        let notPickedUp = 0;
        for (const need of needs || []) {
            total += need.totalReservationQuantity;
            notPickedUp += need.reservationQuantity;
        }
        const show = (selector, value) => { todayReservations.querySelector(selector).textContent = needs ? String(value) : '-'; };
        show('[data-today-total]', total);
        show('[data-today-picked-up]', total - notPickedUp);
        show('[data-today-not-picked-up]', notPickedUp);

        const sections = [2, 1].map(size => createSizeSummary(size, needs || [])).filter(Boolean);
        if (sections.length === 0) {
            sections.push(createSummaryRow('today-reservations__empty', [needs ? '오늘 예약이 없습니다.' : '수량을 확인할 수 없습니다.']));
        }
        todayReservations.querySelector('[data-today-flavors]').replaceChildren(...sections);
    }
    async function load() {
        const requestGeneration = ++generation;
        loaded = false;
        disableButtons(true);
        status.textContent = '현재 수량을 불러오는 중입니다.';
        try {
            const response = await window.secureFetch(panel.dataset.needsUrl, { method: 'GET', cache: 'no-store', redirect: 'error' });
            if (response.status !== 200) throw new Error('Stock lookup failed');
            const needs = await response.json();
            if (!Array.isArray(needs)) throw new Error('Invalid stock data');
            if (requestGeneration !== generation || panel.hidden) return;
            render(needs); renderExtra(needs); renderReservationSummary(needs); loaded = true; status.textContent = ''; disableButtons(false);
        } catch (error) {
            if (requestGeneration !== generation || panel.hidden) return;
            renderExtra(null); // 예전 여분을 보고 판매하지 않도록 비운다.
            renderReservationSummary(null);
            status.textContent = '수량을 확인할 수 없습니다. 새로고침해 주세요.';
            notify('현재 수량을 갱신하지 못했습니다. 새로고침해 확인해 주세요.');
        }
    }
    // 패널은 왼쪽 칸에 항상 펼쳐져 있으므로 페이지를 열 때 바로 조회한다.
    load();
    // 실시간 변경 알림 시 패널을 다시 조회한다. 처리 중이면 처리 완료 후 조회된다.
    document.addEventListener('sse:changed', () => {
        if (!panel.hidden && !writing) load();
    });
    panel.addEventListener('click', async event => {
        const sizeButton = event.target.closest('[data-stock-size]');
        if (sizeButton?.dataset.stockSize) {
            // 호수 전환은 다시 조회하지 않고 열 때 받은 재고로 다시 그린다.
            if (writing || !loaded || panel.hidden || sizeButton.dataset.stockSize === selectedSize) return;
            selectedSize = sizeButton.dataset.stockSize;
            renderSizeButtons();
            render(latestNeeds);
            return;
        }
        const button = event.target.closest('[data-stock-action]');
        if (!button || !panel.contains(button) || button.disabled || writing || !loaded || panel.hidden) return;
        writing = true;
        disableButtons(true);
        const size = selectedSize;
        try {
            const cancelling = button.dataset.stockAction === 'cancel';
            const response = await window.secureFetch(cancelling ? panel.dataset.cancelUrl : panel.dataset.produceUrl, {
                method: 'POST', redirect: 'error',
                body: new URLSearchParams({ cake_id: button.dataset.cakeId, cake_size: size })
            });
            if (response.status === 204) {
                notify(button.dataset.flavor + ' ' + size + '호 1개 ' + (cancelling ? '제작 취소' : '제작 완료'), true);
                window.htmx.trigger(document.body, 'productionStatusChanged');
                if (!panel.hidden) await load();
            } else if (cancelling && response.status === 409) {
                notify('재고가 없어 제작을 취소할 수 없습니다.');
            } else if (response.status === 401 || response.status === 403) {
                notify('로그인 상태와 권한을 확인해 주세요.');
            } else {
                loaded = false;
                notify('처리 결과를 확인할 수 없습니다. 새로고침하여 상태를 확인해 주세요.');
            }
        } catch (error) {
            loaded = false;
            notify('처리 결과를 확인할 수 없습니다. 새로고침하여 상태를 확인해 주세요.');
        } finally {
            writing = false;
            if (!loaded) {
                renderExtra(null);
                renderReservationSummary(null);
            }
            disableButtons(!loaded);
        }
    });
})();
