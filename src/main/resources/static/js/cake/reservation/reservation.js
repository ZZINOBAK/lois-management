function toggleDetailRow(event, id) {
    // 버튼이나 버튼 안쪽을 클릭한 경우는 상세 토글 안함
    if (event.target.closest('button')) {
        return;
    }
    const detail = document.getElementById('detail-' + id);
    if (detail) {
    detail.classList.toggle('hidden');
    }
}


function updateSortButtons(range) {
  document.querySelectorAll('.filters [data-range]').forEach(btn => {
    btn.setAttribute('aria-pressed', String(btn.dataset.range === range));
  });
  const container = document.getElementById('sorts');
    if (!container) return;

    // ✅ 전체(all) 또는 비어있으면 전부 숨김
    if (!range || range === 'all') {
      container.querySelectorAll('[data-show]').forEach(btn => btn.classList.add('hidden'));
      return;
    }

    container.querySelectorAll('[data-show]').forEach(btn => {
      const allow = (btn.dataset.show || "").split(/\s+/).filter(Boolean);
      btn.classList.toggle('hidden', !allow.includes(range));
    });
}

document.body.addEventListener('htmx:beforeRequest', (e) => {
  const current = sessionStorage.getItem('reservationRange') || "all";
    updateSortButtons(current);
});

document.addEventListener('DOMContentLoaded', () => {
   // 기본 진입 화면과 정렬 요청의 범위를 오늘로 맞춘다.
    if (window.location.pathname === '/reservations') {
      sessionStorage.setItem('reservationRange', 'today');
      sessionStorage.removeItem('reservationDate');
      updateSortButtons('today');
      return;
    }

    updateSortButtons(sessionStorage.getItem('reservationRange') || "");
});

document.body.addEventListener('htmx:configRequest', (e) => {
  const elt = e.detail.elt;
    const hxGet = elt?.getAttribute('hx-get') || elt?.getAttribute('data-hx-get') || "";

    // 1) 이번 요청의 range를 "parameters" 또는 "hx-get 쿼리"에서 추출
    let incomingRange = e.detail.parameters?.range;

    if ((!incomingRange || String(incomingRange).trim() === "") && hxGet.includes("range=")) {
      try {
        const u = new URL(hxGet, window.location.origin);
        incomingRange = u.searchParams.get("range");
      } catch {}
    }

    // 2) 들어온 range로 sessionStorage 갱신 (전체면 초기화)
    if (typeof incomingRange === "string") {
      const r = incomingRange.trim();

      if (r === "all") {
        sessionStorage.removeItem("reservationRange");
        sessionStorage.removeItem("reservationDate");
      } else if (r) {
        sessionStorage.setItem("reservationRange", r);
      }
    }

    updateSortButtons(sessionStorage.getItem("reservationRange") || "all");

    // 3) /reservations/list 요청이면 저장된 range/date를 강제 주입
    if (hxGet.includes("/reservations/list")) {
      const savedRange = sessionStorage.getItem("reservationRange") || "all";
      e.detail.parameters["range"] = savedRange;

      if (savedRange === "date") {
        const savedDate = sessionStorage.getItem("reservationDate");
        if (savedDate) e.detail.parameters["date"] = savedDate;
      }
    }
});


function togglePlanCard() {
  const body = document.getElementById("planCardBody");
  const chevron = document.getElementById("planCardChevron");
  if (!body) return;

  body.classList.toggle("hidden");

  // 화살표 방향만 바꾸기(선택)
  if (chevron) {
    chevron.textContent = body.classList.contains("hidden") ? "▸" : "▾";
  }

  // 접힘 상태 저장(선택)
  sessionStorage.setItem("planCardHidden", body.classList.contains("hidden") ? "1" : "0");
}

// 페이지 로드 시 접힘 상태 복원(선택)
document.addEventListener("DOMContentLoaded", () => {
  const body = document.getElementById("planCardBody");
  const chevron = document.getElementById("planCardChevron");
  if (!body) return;

  const hidden = sessionStorage.getItem("planCardHidden") === "1";
  if (hidden) body.classList.add("hidden");
  if (chevron) chevron.textContent = hidden ? "▸" : "▾";
});


// 현재 페이지에서만 유지하며, 새로고침 시 모두 접힌 상태로 시작한다.
const productionSizeExpanded = { One: false, Two: true }

function setProductionSizeExpanded(size, expanded) {
    const body = document.getElementById(`size${size}Body`)
    const chevron = document.getElementById(`size${size}Chevron`)
    if (!body || !chevron) return

    productionSizeExpanded[size] = expanded
    body.style.display = expanded ? 'grid' : 'none'
    chevron.textContent = expanded ? '▴' : '▾'
}

function toggleSizeTwo() {
    setProductionSizeExpanded('Two', !productionSizeExpanded.Two)
}

function toggleSizeOne() {
    setProductionSizeExpanded('One', !productionSizeExpanded.One)
}

document.body.addEventListener('htmx:afterSettle', (e) => {
    // outerHTML 교체의 style 정리가 끝난 제작 현황 section만 복원한다.
    if (!e.detail.elt?.matches('section.plan-card[hx-get="/reservations/production-status"]')) return

    setProductionSizeExpanded('One', productionSizeExpanded.One)
    setProductionSizeExpanded('Two', productionSizeExpanded.Two)
})


// 실시간 변경 알림(sse:changed) 시 마지막 목록 조회와 제작 현황을 다시 불러온다.
const SSE_REFRESH_HEADER = 'X-SSE-Refresh'
const SSE_RETRY_MS = 500
let lastListRequest = null
let inFlightRequests = 0
let sseRetryTimer = null
let sseRestoreDetailIds = []

document.body.addEventListener('htmx:configRequest', (e) => {
    // 위 핸들러가 range/date를 주입한 뒤의 목록 조회만 기억한다.
    if (e.detail.target?.id !== 'list' || String(e.detail.verb || '').toUpperCase() !== 'GET') return
    lastListRequest = { path: e.detail.path, parameters: { ...e.detail.parameters } }
})
document.body.addEventListener('htmx:beforeSend', () => { inFlightRequests++ })
document.body.addEventListener('htmx:afterRequest', () => { inFlightRequests = Math.max(inFlightRequests - 1, 0) })

function defaultListRequest() {
    const range = sessionStorage.getItem('reservationRange') || 'all'
    const parameters = { range }
    const date = sessionStorage.getItem('reservationDate')
    if (range === 'date' && date) parameters.date = date
    return { path: '/reservations/list', parameters }
}

// 모달·다이얼로그·날짜 선택 중이거나 요청 처리 중이면 갱신을 미룬다.
function isDashboardBusy() {
    if (inFlightRequests > 0) return true
    if (document.getElementById('confirm-modal')?.classList.contains('hidden') === false) return true
    if (document.getElementById('date-popover')?.classList.contains('hidden') === false) return true
    if (document.querySelector('[data-christmas-edit-dialog]')?.open) return true
    if (document.getElementById('reservation-edit-dialog')?.open) return true
    if (document.getElementById('deleted-reservations-dialog')?.open) return true
    if (document.querySelector('[data-pickup-dialog]')?.open) return true
    return Boolean(document.querySelector('[data-pickup-cancel-dialog]')?.open)
}

function refreshDashboardFromSse() {
    if (!window.htmx || !document.getElementById('list')) return
    clearTimeout(sseRetryTimer)
    if (isDashboardBusy()) {
        sseRetryTimer = setTimeout(refreshDashboardFromSse, SSE_RETRY_MS)
        return
    }
    sseRestoreDetailIds = [...document.querySelectorAll('#list .detail-row:not(.hidden)')].map(row => row.id)
    const request = lastListRequest || defaultListRequest()
    htmx.ajax('GET', request.path, {
        target: '#list', swap: 'innerHTML', values: request.parameters,
        headers: { [SSE_REFRESH_HEADER]: 'true' }
    })
    htmx.trigger(document.body, 'productionStatusChanged')
}

document.body.addEventListener('htmx:afterSwap', (e) => {
    // 실시간 갱신 전에 펼쳐 두었던 상세 행을 다시 펼친다.
    if (e.detail.target?.id !== 'list' || !e.detail.requestConfig?.headers?.[SSE_REFRESH_HEADER]) return
    for (const id of sseRestoreDetailIds) document.getElementById(id)?.classList.remove('hidden')
    sseRestoreDetailIds = []
})

document.addEventListener('sse:changed', refreshDashboardFromSse)


// 크리스마스 수정 창: 서버가 채운 창 내용을 받으면 열고, 닫기 버튼으로 닫는다.
// 저장·삭제가 성공하면 #list(크리스마스 화면)가 통째로 바뀌면서 창도 함께 사라진다.
document.body.addEventListener('htmx:afterSwap', (e) => {
    if (e.detail.target?.id === 'christmas-edit-dialog') e.detail.target.showModal()
})

// 예약 대시보드 수정 창: 내용을 받으면 열고, 저장에 성공하면 닫은 뒤 보던 목록(탭·날짜·페이지)을 다시 불러온다.
document.body.addEventListener('htmx:afterSwap', (e) => {
    if (e.detail.target?.id === 'reservation-edit-dialog') e.detail.target.showModal()
})
document.body.addEventListener('htmx:afterRequest', (e) => {
    if (!e.detail.successful || !e.detail.elt?.matches?.('[data-reservation-edit]')) return
    e.detail.elt.closest('dialog')?.close()
    refreshDashboardFromSse()
})

document.body.addEventListener('click', (e) => {
    if (e.target.closest('[data-christmas-edit-close]')) e.target.closest('dialog')?.close()
})

// 삭제된 예약 창: 내용을 받으면 열고, 닫기 버튼으로 닫는다. 페이지를 옮길 때는 이미 열려 있으므로 내용만 바뀐다.
document.body.addEventListener('htmx:afterSwap', (e) => {
    const dialog = e.detail.target
    if (dialog?.id !== 'deleted-reservations-dialog') return
    if (!dialog.open) dialog.showModal()
})
document.body.addEventListener('click', (e) => {
    if (e.target.closest('[data-deleted-close]')) e.target.closest('dialog')?.close()
})

// 복구 버튼: 요청을 보내기 전에 확인 창을 띄우고, "예"를 누를 때만 보낸다.
let sendRestoreRequest = null
document.body.addEventListener('htmx:confirm', (e) => {
    if (!e.detail.elt?.matches?.('[data-restore]')) return
    e.preventDefault()
    sendRestoreRequest = () => e.detail.issueRequest(true)
    document.querySelector('[data-restore-confirm]').showModal()
})
document.body.addEventListener('click', (e) => {
    const accepted = e.target.closest('[data-restore-yes]')
    if (!accepted && !e.target.closest('[data-restore-no]')) return
    e.target.closest('dialog').close()
    if (accepted) sendRestoreRequest?.()
    sendRestoreRequest = null
})

// 저장·삭제가 실패하면 창 안에 안내를 보여 준다. (창이 화면 맨 위에 떠 있어 기존 토스트는 가려진다)
document.body.addEventListener('htmx:responseError', (e) => {
    // 대기 행의 삭제 버튼은 창이 없으므로 알림으로 알린다
    if (e.detail.elt?.matches?.('[data-christmas-row-delete]')) {
        alert(e.detail.xhr.status === 404 ? '대기를 찾을 수 없어요. 이미 삭제되었을 수 있어요.' : '삭제하지 못했어요. 잠시 후 다시 시도해 주세요.')
        return
    }
    // 삭제된 예약 창의 복구 버튼: 서버가 X-Restore-Error 헤더로 실패 사유를 보낸다
    if (e.detail.elt?.matches?.('[data-restore]')) {
        const reason = e.detail.xhr.getResponseHeader('X-Restore-Error')
        alert(reason === 'NOT_DELETED' ? '이미 복구된 예약이에요.' :
              reason === 'PAST' ? '지난 예약은 복구할 수 없어요.' :
              reason === 'DUPLICATE' ? '이미 같은 예약이 있어요.' :
              '복구하지 못했어요. 잠시 후 다시 시도해 주세요.')
        return
    }
    const form = e.detail.elt?.closest('.christmas-edit')
    if (!form) {
        if (String(e.detail.requestConfig?.verb || '').toLowerCase() === 'delete') {
            const status = e.detail.xhr.status
            alert(status === 409 ? '픽업 취소 후 삭제할 수 있어요.' :
                  status === 404 ? '이미 삭제된 예약이에요.' :
                  '삭제하지 못했어요. 잠시 후 다시 시도해 주세요.')
        }
        return
    }
    const message = form.querySelector('[data-christmas-edit-error]')
    const status = e.detail.xhr.status
    const deleting = String(e.detail.requestConfig?.verb || '').toLowerCase() === 'delete'
    // 추가·수정 창은 서버가 X-Christmas-Error 헤더로 실패 사유를 보낸다
    const reason = e.detail.xhr.getResponseHeader('X-Christmas-Error')
    message.textContent =
        reason === 'DUPLICATE' ? '이미 예약된 건입니다.' :
        reason === 'FULL' ? '이 시간은 예약이 꽉 찼어요.' :
        reason === 'INVALID_PHONE' ? '연락처 4자리를 모두 숫자로 입력해 주세요.' :
        status === 409 ? (deleting ? '픽업 취소 후 삭제할 수 있어요.' : '예약 상태가 바뀌었어요. 창을 닫고 화면을 확인해 주세요.') :
        status === 400 ? '입력한 값을 확인해 주세요.' :
        status === 404 ? '예약을 찾을 수 없어요. 이미 삭제되었을 수 있어요.' :
        '처리하지 못했어요. 잠시 후 다시 시도해 주세요.'
    message.hidden = false
})

// 크리스마스 추가·수정 창 연락처: 숫자만 남기고, 4자리를 채우면 다음 칸으로 이동한다.
// 두 칸이 모두 4자리일 때만 010-XXXX-XXXX를 숨은 contact 칸에 넣는다.
// 덜 채웠으면 처음 값(추가 창은 빈 값 → 서버가 형식 오류로 안내, 수정 창은 기존 연락처 유지)으로 둔다.
// 빈 칸에서 지우기(Backspace)를 누르면 앞 칸으로 돌아간다.
document.body.addEventListener('input', (e) => {
    const part = e.target.closest?.('[data-phone-part]')
    if (!part) return
    part.value = part.value.replace(/[^0-9]/g, '').slice(0, 4)
    const form = part.closest('form')
    const parts = [...form.querySelectorAll('[data-phone-part]')]
    const contact = form.querySelector('[data-phone-contact]')
    contact.dataset.original ??= contact.defaultValue
    contact.value = parts.every(p => p.value.length === 4)
        ? '010-' + parts.map(p => p.value).join('-')
        : contact.dataset.original
    if (part.value.length === 4) parts[parts.indexOf(part) + 1]?.focus()
})

// 크리스마스 수정 창 날짜: 년·월·일을 합쳐 숨은 resDate(yyyy-MM-dd)에 넣는다.
// 그 달에 없는 날(예: 2월 30일)은 고를 수 없게 막고, 이미 골라져 있으면 그 달 마지막 날로 맞춘다.
document.body.addEventListener('change', (e) => {
    const picker = e.target.closest?.('[data-date-picker]')
    if (!picker || !e.target.matches('[data-date-part]')) return
    const part = (name) => picker.querySelector(`[data-date-part="${name}"]`)
    const year = Number(part('year').value)
    const month = Number(part('month').value)
    const lastDay = new Date(year, month, 0).getDate()
    for (const option of part('day').options) option.disabled = Number(option.value) > lastDay
    if (Number(part('day').value) > lastDay) part('day').value = String(lastDay)
    const pad = (n) => String(n).padStart(2, '0')
    picker.querySelector('[data-date-value]').value = `${year}-${pad(month)}-${pad(part('day').value)}`
})

document.body.addEventListener('keydown', (e) => {
    const part = e.target.closest?.('[data-phone-part]')
    if (!part || e.key !== 'Backspace' || part.value !== '') return
    const parts = [...part.closest('form').querySelectorAll('[data-phone-part]')]
    parts[parts.indexOf(part) - 1]?.focus()
})
