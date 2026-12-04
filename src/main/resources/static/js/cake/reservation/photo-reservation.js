let currentReservations = [];

function normalizeReservationTime(value) {
    if (!value) return '';

    const original = String(value).trim();

    // 범위가 있으면 시작 시간만 추출
    const time = original.split(/[~～〜\-]/)[0].trim();

    // 2시, 2시 30분, 2:30, 14:30 처리
    const match = time.match(/^(\d{1,2})(?:시|:)(?:\s*(\d{1,2})\s*분?)?$/);

    if (!match) return original;

    let hour = Number(match[1]);
    const minute = Number(match[2] ?? 0);

    if (minute > 59) return original;

    // 영업시간 10:00~21:00 기준
    if (hour >= 1 && hour <= 9) {
        hour += 12;
    }

    if (hour < 10 || hour > 21) return original;

    return `${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}`;
}

function renderReservations(reservations) {
    currentReservations = reservations.map(reservation => {

            const originalTime = reservation.resTime ?? '';
            const hasRange = /[~～〜-]/.test(originalTime);

            return {
                ...reservation,
                resTime: normalizeReservationTime(originalTime),
                cakeSize: reservation.cakeSize ?? 2,
                contact: reservation.contact?.trim() || '0000-0000',
                isPaid: reservation.isPaid ?? false,
                note: hasRange
                    ? [reservation.note, `예약시간: ${originalTime}`]
                        .filter(Boolean)
                        .join(', ')
                    : reservation.note
            };
        });

        reservations = currentReservations;

    const container = document.getElementById('analysis-result');
    container.replaceChildren();

    const table = document.createElement('table');
    const tbody = document.createElement('tbody');

    const columns = [
        ['day', '일'],
        ['resTime', '시간'],
        ['cakeSize', '호수'],
        ['contact', '연락처'],
        ['note', '메모']
    ];

    const header = document.createElement('tr');

    const selectHeader = document.createElement('th');
    selectHeader.textContent = '선택';
    header.appendChild(selectHeader);

    columns.forEach(([, label]) => {
        const th = document.createElement('th');
        th.textContent = label;
        header.appendChild(th);
    });

    const cakeHeader = document.createElement('th');
    cakeHeader.textContent = '케이크';
    header.appendChild(cakeHeader);

    const paidHeader = document.createElement('th');
    paidHeader.textContent = '결제';
    header.appendChild(paidHeader);

    table.appendChild(header);

    reservations.forEach((reservation) => {

        const tr = document.createElement('tr');

        // 기본적으로 모든 예약을 저장 대상으로 선택
        reservation.selected = true;

        const selectCell = document.createElement('td');
        const checkbox = document.createElement('input');

        checkbox.type = 'checkbox';
        checkbox.checked = true;

        checkbox.addEventListener('change', () => {
            reservation.selected = checkbox.checked;
        });

        selectCell.appendChild(checkbox);
        tr.appendChild(selectCell);

        columns.forEach(([field]) => {
            const td = document.createElement('td');
            const input = document.createElement('input');

            input.type = field === 'day' || field === 'cakeSize'
                ? 'number'
                : 'text';

            input.value = reservation[field] ?? '';

            // 수정한 값을 데이터에도 반영
            input.addEventListener('input', () => {
                reservation[field] =
                    input.value === ''
                        ? null
                        : (input.type === 'number'
                            ? Number(input.value)
                            : input.value);
            });

            td.appendChild(input);
            tr.appendChild(td);
        });

        // 실제 DB 케이크 목록으로 선택지 생성
        const cakeCell = document.createElement('td');
        const cakeSelect = document.createElement('select');

        const defaultOption = document.createElement('option');
        defaultOption.value = '';
        defaultOption.textContent = '케이크 선택';
        cakeSelect.appendChild(defaultOption);

        window.cakeOptions.forEach(cake => {
            const option = document.createElement('option');
            option.value = cake.id;
            option.textContent = cake.flavor;
            cakeSelect.appendChild(option);
        });

        // AI가 추출한 케이크 이름과 DB 이름이 일치하면 자동 선택
        const matchedCake = window.cakeOptions.find(
            cake => cake.flavor === reservation.cakeFlavor
        );

        if (matchedCake) {
            cakeSelect.value = String(matchedCake.id);
            reservation.cakeId = matchedCake.id;
        } else {
            reservation.cakeId = null;
        }

        // 사용자가 변경하면 실제 cakeId 갱신
        cakeSelect.addEventListener('change', () => {
            reservation.cakeId = cakeSelect.value
                ? Number(cakeSelect.value)
                : null;
        });

        cakeCell.appendChild(cakeSelect);
        tr.appendChild(cakeCell);

        const paidCell = document.createElement('td');
        const paidSelect = document.createElement('select');

        [
            ['', '미확인'],
            ['true', '결제'],
            ['false', '미결제']
        ].forEach(([value, label]) => {
            const option = document.createElement('option');
            option.value = value;
            option.textContent = label;
            paidSelect.appendChild(option);
        });

        paidSelect.value = reservation.isPaid == null
            ? ''
            : String(reservation.isPaid);

        paidSelect.addEventListener('change', () => {
            reservation.isPaid = paidSelect.value === ''
                ? null
                : paidSelect.value === 'true';
        });

        paidCell.appendChild(paidSelect);
        tr.appendChild(paidCell);
        tbody.appendChild(tr);
    });

    table.appendChild(tbody);
    container.appendChild(table);
}


document.addEventListener('DOMContentLoaded', () => {
    const saveButton = document.getElementById('save-button');

    const imageInput = document.getElementById('reservation-image');
    const analyzeButton = document.getElementById('analyze-button');
    const status = document.getElementById('analysis-status');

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

            status.textContent = `${data.reservations.length}건의 예약을 추출했습니다.`;

            // 추출 결과를 임시로 JSON 형태로 표시
            renderReservations(data.reservations);

        } catch (error) {
            status.textContent = `분석 실패: ${error.message}`;
        } finally {
            analyzeButton.disabled = false;
        }
    });

    document.getElementById('sample-button').addEventListener('click', () => {
        const data = { reservations: sampleReservations };

        status.textContent = `${data.reservations.length}건의 예약을 불러왔습니다. (테스트 데이터)`;

        renderReservations(data.reservations);
    });

    const yearInput = document.getElementById('reservation-year');
    const monthSelect = document.getElementById('reservation-month');

    const today = new Date();

    // 현재 연도를 기본값으로 설정
    yearInput.value = today.getFullYear();

    // 1월부터 12월까지 생성
    for (let month = 1; month <= 12; month++) {
        const option = document.createElement('option');
        option.value = month;
        option.textContent = `${month}월`;
        monthSelect.appendChild(option);
    }

    // 현재 월을 기본값으로 설정
    monthSelect.value = today.getMonth() + 1;

    document.getElementById('validate-button').addEventListener('click', () => {
        const year = Number(document.getElementById('reservation-year').value);
        const month = Number(document.getElementById('reservation-month').value);

        const selected = currentReservations.filter(r => r.selected);

        saveButton.disabled = true;

        const errors = [];

        if (!Number.isInteger(year) || year < 1 || year > 9999 ||
            !Number.isInteger(month) || month < 1 || month > 12) {
            errors.push('예약 연도와 월을 확인하세요.');
        }

        if (selected.length === 0) {
            errors.push('저장할 예약을 선택하세요.');
        }

        selected.forEach((r, index) => {
            const row = currentReservations.indexOf(r) + 1;

            if (!Number.isInteger(r.day) || r.day < 1 || r.day > 31) {
                errors.push(`${row}번: 날짜를 확인하세요.`);
            } else if (errors.length === 0 || (year >= 1 && year <= 9999 && month >= 1 && month <= 12)) {
                const maxDay = new Date(year, month, 0).getDate();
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
        const year = Number(document.getElementById('reservation-year').value);
        const month = Number(document.getElementById('reservation-month').value);

        const reservations = currentReservations
            .filter(r => r.selected)
            .map(r => ({
                resDate: `${year}-${String(month).padStart(2, '0')}-${String(r.day).padStart(2, '0')}`,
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

            const response = await fetch('/reservations/photo/save', {
                method: 'POST',
                headers,
                body: JSON.stringify(reservations)
            });

            if (!response.ok) {
                throw new Error(`HTTP ${response.status}`);
            }

            alert(await response.text());

        } catch (error) {
            alert(`전송 실패: ${error.message}`);
        }
    });


    document.getElementById('analysis-result').addEventListener('input', () => {
        saveButton.disabled = true;
    });

    document.getElementById('analysis-result').addEventListener('change', () => {
        saveButton.disabled = true;
    });

    document.getElementById('reservation-year').addEventListener('input', () => {
        saveButton.disabled = true;
    });

    document.getElementById('reservation-month').addEventListener('change', () => {
        saveButton.disabled = true;
    });
});


