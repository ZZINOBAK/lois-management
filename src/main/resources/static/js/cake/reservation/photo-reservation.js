let currentReservations = [];

// 분석한 원본 사진 (행별 사진 조각을 자를 때 사용). 불러오지 못하면 null
let sourceImage = null;
let sourceImageUrl = null;

// 사진 조각 여백 (0~1000 비율 기준), 그릴 때 최대 해상도(px). 표시 크기는 CSS가 칸 너비에 맞춤
const CROP_PADDING = 20;
const CROP_MAX_WIDTH = 1000;

function currentMonth() {
    return new Date().getMonth() + 1;
}

// 예약은 과거일 수 없으므로 이번 달 이상이면 올해, 작으면 내년
function yearOf(month) {
    const today = new Date();
    return month >= today.getMonth() + 1
        ? today.getFullYear()
        : today.getFullYear() + 1;
}

// 이번 달이 아닌 행은 사람이 꼭 확인하도록 강조
function updateMonthHighlight(tr, month) {
    tr.classList.toggle('next-month', month != null && month !== currentMonth());
}

function loadImage(file) {
    return new Promise((resolve, reject) => {
        const url = URL.createObjectURL(file);
        const img = new Image();
        img.onload = () => resolve({ img, url });
        img.onerror = () => {
            URL.revokeObjectURL(url);
            reject(new Error('사진을 불러올 수 없습니다.'));
        };
        img.src = url;
    });
}

function setSourceImage(loaded) {
    if (sourceImageUrl) {
        URL.revokeObjectURL(sourceImageUrl);
    }
    sourceImage = loaded?.img ?? null;
    sourceImageUrl = loaded?.url ?? null;
}

function createCell(child, className) {
    const td = document.createElement('td');
    if (className) {
        td.className = className;
    }
    if (child instanceof Node) {
        td.appendChild(child);
    } else {
        td.textContent = child ?? '';
    }
    return td;
}

// 일반 입력칸: 수정한 값을 데이터에도 반영 (className: 열 스타일용)
function createInputCell(reservation, field, type, className) {
    const input = document.createElement('input');
    input.type = type;
    input.className = className;
    input.value = reservation[field] ?? '';

    input.addEventListener('input', () => {
        reservation[field] =
            input.value === ''
                ? null
                : (type === 'number' ? Number(input.value) : input.value);
    });

    return createCell(input);
}

// 연락처(뒤 8자리): 숫자만 받아 입력하는 동안 xxxx-xxxx 형식으로 맞춤
function formatContact(value) {
    const digits = String(value ?? '').replace(/\D/g, '').slice(0, 8);
    return digits.length > 4 ? `${digits.slice(0, 4)}-${digits.slice(4)}` : digits;
}

function createContactCell(reservation) {
    const input = document.createElement('input');
    input.type = 'text';
    input.inputMode = 'numeric';
    input.className = 'field-contact';
    input.value = reservation.contact ?? '';

    input.addEventListener('input', () => {
        input.value = formatContact(input.value);
        reservation.contact = input.value === '' ? null : input.value;
    });

    return createCell(input);
}

function createMonthCell(reservation, tr) {
    const select = document.createElement('select');
    select.className = 'field-month';

    const defaultOption = document.createElement('option');
    defaultOption.value = '';
    defaultOption.textContent = '월 선택';
    select.appendChild(defaultOption);

    for (let month = 1; month <= 12; month++) {
        const option = document.createElement('option');
        option.value = String(month);
        option.textContent = `${month}월`;
        select.appendChild(option);
    }

    select.value = reservation.month ? String(reservation.month) : '';

    select.addEventListener('change', () => {
        reservation.month = select.value ? Number(select.value) : null;
        updateMonthHighlight(tr, reservation.month);
    });

    return createCell(select);
}

// 실제 DB 케이크 목록으로 선택지 생성, 서버가 매칭한 cakeId가 있으면 자동 선택
function createCakeCell(reservation) {
    const select = document.createElement('select');
    select.className = 'field-cake';

    const defaultOption = document.createElement('option');
    defaultOption.value = '';
    defaultOption.textContent = '케이크 선택';
    select.appendChild(defaultOption);

    window.cakeOptions.forEach(cake => {
        const option = document.createElement('option');
        option.value = cake.id;
        option.textContent = cake.flavor;
        select.appendChild(option);
    });

    if (reservation.cakeId) {
        select.value = String(reservation.cakeId);
    }

    select.addEventListener('change', () => {
        reservation.cakeId = select.value ? Number(select.value) : null;
    });

    return createCell(select);
}

// 숫자 값 드롭다운 (일, 호수). 목록에 없는 서버 값은 지우지 않고 선택지에 추가
function createNumberSelectCell(reservation, field, values, unit, placeholder, className) {
    const select = document.createElement('select');
    select.className = className;

    const defaultOption = document.createElement('option');
    defaultOption.value = '';
    defaultOption.textContent = placeholder;
    select.appendChild(defaultOption);

    const current = reservation[field];
    const options = [...values];
    if (Number.isInteger(current) && !options.includes(current)) {
        options.push(current);
        options.sort((a, b) => a - b);
    }

    options.forEach(value => {
        const option = document.createElement('option');
        option.value = String(value);
        option.textContent = `${value}${unit}`;
        select.appendChild(option);
    });

    select.value = current == null ? '' : String(current);

    select.addEventListener('change', () => {
        reservation[field] = select.value ? Number(select.value) : null;
    });

    return createCell(select);
}

const DAY_VALUES = Array.from({ length: 31 }, (_, i) => i + 1);
// 판매 사이즈는 1호·2호 (다른 예약 화면과 동일)
const CAKE_SIZE_VALUES = [1, 2];

// 예약 가능 시간(09:30~21:00)을 30분 단위로 선택
function timeOptions() {
    const times = [];
    for (let minutes = 9 * 60 + 30; minutes <= 21 * 60; minutes += 30) {
        const hour = String(Math.floor(minutes / 60)).padStart(2, '0');
        const minute = String(minutes % 60).padStart(2, '0');
        times.push(`${hour}:${minute}`);
    }
    return times;
}

function createTimeCell(reservation) {
    const select = document.createElement('select');
    select.className = 'field-time';

    const defaultOption = document.createElement('option');
    defaultOption.value = '';
    defaultOption.textContent = '시간 선택';
    select.appendChild(defaultOption);

    const times = timeOptions();

    // 서버가 준 시간이 30분 단위가 아니면(예: 14:15) 지우지 않고 선택지에 추가
    if (reservation.resTime && !times.includes(reservation.resTime)) {
        times.push(reservation.resTime);
        times.sort();
    }

    times.forEach(time => {
        const option = document.createElement('option');
        option.value = time;
        option.textContent = time;
        select.appendChild(option);
    });

    select.value = reservation.resTime ?? '';

    select.addEventListener('change', () => {
        reservation.resTime = select.value || null;
    });

    return createCell(select);
}

function createPaidCell(reservation) {
    const select = document.createElement('select');
    select.className = 'field-paid';

    [
        ['', '미확인'],
        ['true', '결제'],
        ['false', '미결제']
    ].forEach(([value, label]) => {
        const option = document.createElement('option');
        option.value = value;
        option.textContent = label;
        select.appendChild(option);
    });

    select.value = reservation.isPaid == null ? '' : String(reservation.isPaid);

    select.addEventListener('change', () => {
        reservation.isPaid = select.value === ''
            ? null
            : select.value === 'true';
    });

    return createCell(select);
}

function createNoPhotoCell(text = '위치 없음') {
    const span = document.createElement('span');
    span.className = 'no-photo';
    span.textContent = text;
    return createCell(span, 'col-photo');
}

// box [ymin, xmin, ymax, xmax] (0~1000 비율)로 원본 사진에서 해당 예약 부분만 잘라 표시
function createPhotoCell(reservation) {
    // 사람이 직접 추가한 행은 사진 위치가 없음
    if (reservation.manual) {
        return createNoPhotoCell('수동 추가');
    }

    const box = reservation.box;
    if (!sourceImage || !Array.isArray(box) || box.length !== 4) {
        return createNoPhotoCell();
    }

    const clamp = value => Math.min(1000, Math.max(0, Number(value)));
    const [ymin, xmin, ymax, xmax] = box;

    const top = clamp(ymin - CROP_PADDING);
    const left = clamp(xmin - CROP_PADDING);
    const bottom = clamp(ymax + CROP_PADDING);
    const right = clamp(xmax + CROP_PADDING);

    const width = sourceImage.naturalWidth;
    const height = sourceImage.naturalHeight;

    const sx = left / 1000 * width;
    const sy = top / 1000 * height;
    const sw = (right - left) / 1000 * width;
    const sh = (bottom - top) / 1000 * height;

    if (!(sw > 0 && sh > 0)) {
        return createNoPhotoCell();
    }

    const canvas = document.createElement('canvas');
    // 원본 해상도로 그려야 크게 표시해도 글씨가 흐려지지 않음
    canvas.width = Math.round(Math.min(sw, CROP_MAX_WIDTH));
    canvas.height = Math.round(canvas.width * sh / sw);
    canvas.getContext('2d').drawImage(sourceImage, sx, sy, sw, sh, 0, 0, canvas.width, canvas.height);

    return createCell(canvas, 'col-photo');
}

function renderReservations(reservations) {
    // 시간 변환·사이즈 기본값·월 결정은 서버에서 처리됨
    currentReservations = reservations.map(reservation => ({
        ...reservation,
        cakeId: reservation.cakeId ?? null,
        contact: reservation.contact?.trim() || '0000-0000',
        isPaid: reservation.isPaid ?? false,
        // 기본적으로 모든 예약을 저장 대상으로 선택
        selected: true
    }));

    const container = document.getElementById('analysis-result');
    container.replaceChildren();

    const table = document.createElement('table');
    table.className = 'photo-table';
    const thead = document.createElement('thead');
    const tbody = document.createElement('tbody');

    const header = document.createElement('tr');
    ['선택', '연번', '월', '일', '시간', '케이크', '호수', '연락처', '결제', '사진', '메모']
        .forEach(label => {
            const th = document.createElement('th');
            th.textContent = label;
            header.appendChild(th);
        });
    thead.appendChild(header);
    table.appendChild(thead);

    currentReservations.forEach((reservation, index) => {
        tbody.appendChild(createRow(reservation, index));
    });

    table.appendChild(tbody);
    container.appendChild(table);
}

// 예약 한 건의 표 행 (분석 결과 표시와 행 추가에서 같이 사용)
function createRow(reservation, index) {
    const tr = document.createElement('tr');

    const checkbox = document.createElement('input');
    checkbox.type = 'checkbox';
    checkbox.checked = reservation.selected;
    checkbox.addEventListener('change', () => {
        reservation.selected = checkbox.checked;
    });

    tr.appendChild(createCell(checkbox));
    tr.appendChild(createCell(String(index + 1), 'col-no'));
    tr.appendChild(createMonthCell(reservation, tr));
    tr.appendChild(createNumberSelectCell(reservation, 'day', DAY_VALUES, '일', '일 선택', 'field-day'));
    tr.appendChild(createTimeCell(reservation));
    tr.appendChild(createCakeCell(reservation));
    tr.appendChild(createNumberSelectCell(reservation, 'cakeSize', CAKE_SIZE_VALUES, '호', '호수 선택', 'field-size'));
    tr.appendChild(createContactCell(reservation));
    tr.appendChild(createPaidCell(reservation));
    tr.appendChild(createPhotoCell(reservation));

    const noteCell = createInputCell(reservation, 'note', 'text', 'field-note');
    noteCell.classList.add('col-note');
    tr.appendChild(noteCell);

    updateMonthHighlight(tr, reservation.month);
    return tr;
}

// AI가 빠뜨린 예약을 직접 입력하기 위한 빈 행 (맨 아래에 추가)
// 기본값: 오늘 날짜, 서버 기본 호수, 미결제. 시간·케이크·연락처·메모는 빈칸
function addEmptyRow() {
    const tbody = document.querySelector('#analysis-result .photo-table tbody');
    if (!tbody) return;

    const today = new Date();
    const reservation = {
        month: today.getMonth() + 1,
        day: today.getDate(),
        resTime: null,
        cakeFlavor: null,
        cakeId: null,
        cakeSize: window.defaultCakeSize ?? null,
        contact: null,
        note: null,
        isPaid: false,
        box: null,
        manual: true,
        selected: true
    };

    currentReservations.push(reservation);
    tbody.appendChild(createRow(reservation, currentReservations.length - 1));
}


document.addEventListener('DOMContentLoaded', () => {
    const saveButton = document.getElementById('save-button');

    const imageInput = document.getElementById('reservation-image');
    const analyzeButton = document.getElementById('analyze-button');
    const status = document.getElementById('analysis-status');
    const addRowButton = document.getElementById('add-row-button');

    imageInput.addEventListener('change', () => {
        const image = imageInput.files[0];

        // 사진을 선택했을 때만 분석 버튼 활성화
        analyzeButton.disabled = !image;

        if (image) {
            status.textContent = `선택한 사진: ${image.name}`;
        } else {
            status.textContent = '';
        }
    });

    analyzeButton.addEventListener('click', async () => {
        const image = imageInput.files[0];
        if (!image) return;

        const formData = new FormData();
        formData.append('image', image);

        // 중복 API 호출 방지
        analyzeButton.disabled = true;
        status.textContent = '사진 분석 중...';

        // 사진 조각용 원본은 분석과 동시에 불러옴. 못 불러와도 분석 결과는 표시
        const imagePromise = loadImage(image).catch(() => null);

        try {
            const csrfToken = document.querySelector('meta[name="_csrf"]')?.content;
            const csrfHeader = document.querySelector('meta[name="_csrf_header"]')?.content;

            const headers = {};
            if (csrfToken && csrfHeader) {
                headers[csrfHeader] = csrfToken;
            }

            const response = await fetch('/gemini/extract', {
                method: 'POST',
                headers,
                body: formData
            });

            if (!response.ok) {
                throw new Error(`HTTP ${response.status}`);
            }

            const data = await response.json();

            setSourceImage(await imagePromise);

            status.textContent = `${data.reservations.length}건의 예약을 추출했습니다.`;

            renderReservations(data.reservations);

            // 분석 결과가 있어야 행 추가 가능
            addRowButton.disabled = false;

        } catch (error) {
            status.textContent = `분석 실패: ${error.message}`;
        } finally {
            analyzeButton.disabled = false;
        }
    });

    addRowButton.addEventListener('click', () => {
        addEmptyRow();

        // 행이 바뀌었으므로 다시 검증해야 저장 가능
        saveButton.disabled = true;
    });

    document.getElementById('validate-button').addEventListener('click', () => {
        const selected = currentReservations.filter(r => r.selected);

        saveButton.disabled = true;

        const errors = [];

        if (selected.length === 0) {
            errors.push('저장할 예약을 선택하세요.');
        }

        selected.forEach(r => {
            const row = currentReservations.indexOf(r) + 1;
            const hasMonth = Number.isInteger(r.month) && r.month >= 1 && r.month <= 12;

            if (!hasMonth) {
                errors.push(`${row}번: 월을 선택하세요.`);
            }

            if (!Number.isInteger(r.day) || r.day < 1 || r.day > 31) {
                errors.push(`${row}번: 날짜를 확인하세요.`);
            } else if (hasMonth) {
                const maxDay = new Date(yearOf(r.month), r.month, 0).getDate();
                if (r.day > maxDay) {
                    errors.push(`${row}번: 존재하지 않는 날짜입니다.`);
                }
            }

            if (!r.resTime || !/^([01]\d|2[0-3]):[0-5]\d$/.test(r.resTime)) {
                errors.push(`${row}번: 시간을 확인하세요.`);
            }

            if (!r.cakeId) {
                errors.push(`${row}번: 케이크를 선택하세요.`);
            }

            if (!Number.isInteger(r.cakeSize) || r.cakeSize < 1) {
                errors.push(`${row}번: 케이크 호수를 확인하세요.`);
            }

            if (!r.contact ||
                !(/^(\d{4}-?\d{4}|000-0000-0000)$/.test(r.contact))) {
                errors.push(`${row}번: 연락처를 확인하세요.`);
            }

            if (r.isPaid === null || r.isPaid === undefined) {
                errors.push(`${row}번: 결제 여부를 선택하세요.`);
            }
        });

        document.getElementById('validation-status').textContent =
            errors.length === 0
                ? `${selected.length}건 검증 완료. 저장 가능합니다.`
                : errors.join('\n');

        // 모든 검증을 통과한 경우에만 저장 버튼 활성화
        saveButton.disabled = errors.length !== 0;
    });


    saveButton.addEventListener('click', async () => {
        const reservations = currentReservations
            .filter(r => r.selected)
            .map(r => ({
                resDate: `${yearOf(r.month)}-${String(r.month).padStart(2, '0')}-${String(r.day).padStart(2, '0')}`,
                resTime: r.resTime,
                cakeId: r.cakeId,
                cakeSize: r.cakeSize,
                contact: r.contact === '000-0000-0000'
                    ? r.contact
                    : `010-${r.contact.replace(/^010-/, '')}`,
                paid: r.isPaid,
                note: r.note
            }));

        if (!confirm(`${reservations.length}건의 예약을 전송하시겠습니까?`)) {
            return;
        }

        saveButton.disabled = true;

        try {
            const csrfToken = document.querySelector('meta[name="_csrf"]')?.content;
            const csrfHeader = document.querySelector('meta[name="_csrf_header"]')?.content;

            const headers = {
                'Content-Type': 'application/json'
            };

            if (csrfToken && csrfHeader) {
                headers[csrfHeader] = csrfToken;
            }

            headers['Authorization'] = 'Bearer ' + await ensureToken();

            const response = await fetch('/api/reservations/photo/save', {
                method: 'POST',
                headers,
                body: JSON.stringify(reservations)
            });

            if (response.status === 401) clearToken();

            if (!response.ok) {
                throw new Error(`HTTP ${response.status}`);
            }

            alert(await response.text());
            // 저장 완료 후 예약 페이지로 이동
            location.href = '/reservations';

        } catch (error) {
            alert(`전송 실패: ${error.message}`);
        }
    });


    // 결과를 수정하면 다시 검증해야 저장 가능
    document.getElementById('analysis-result').addEventListener('input', () => {
        saveButton.disabled = true;
    });

    document.getElementById('analysis-result').addEventListener('change', () => {
        saveButton.disabled = true;
    });
});
