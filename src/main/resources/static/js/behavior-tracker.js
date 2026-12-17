/*!
 * atlas-shop behavior tracker
 * 상품 상세 화면의 섹션 노출/체류/클릭/퍼널 이벤트를 비동기로 수집해
 * POST /api/analytics/events 로 전송하는 경량 스니펫 (외부 라이브러리 없음).
 *
 *  - 노출: [data-track-section] 요소가 뷰포트에 10% 이상 보이면 section_impression (섹션당 1회)
 *  - 체류: 보이기 시작한 시점 ~ 벗어나거나 페이지를 떠나는 시점의 경과 ms 를 section_dwell_time 으로 전송
 *  - 클릭: [data-track-section] 안의 링크/버튼([data-track-click]) 클릭을 click_event 로 전송
 *  - 퍼널: 페이지 진입(product_view)·[data-track-funnel] 폼 제출(add_to_cart)을 funnel_step 으로 전송
 *
 * 페이지 동작을 막지 않도록 IntersectionObserver + navigator.sendBeacon(실패 시 fetch keepalive)을 쓰고,
 * 이벤트는 소량 큐에 모아 배치(JSON 배열)로 보낸다. pagehide/visibilitychange 시 남은 큐를 즉시 비운다.
 */
(function () {
  'use strict';

  var body = document.body;
  if (!body || typeof window.IntersectionObserver !== 'function') {
    return;
  }

  var productId = parseInt(body.getAttribute('data-product-id') || '', 10);
  if (isNaN(productId) || productId <= 0) {
    productId = null;
  }
  var endpoint = body.getAttribute('data-analytics-endpoint') || '/api/analytics/events';

  var SID_STORAGE_KEY = 'atlas_analytics_session_id';
  var MIN_DWELL_MS = 250;
  var FLUSH_DELAY_MS = 1500;
  var MAX_BATCH_SIZE = 20;
  var VISIBLE_RATIO = 0.1;

  // ---------------------------------------------------------------- session id (browser session 단위)
  function newSessionId() {
    try {
      if (window.crypto && typeof window.crypto.randomUUID === 'function') {
        return 's-' + window.crypto.randomUUID();
      }
    } catch (e) { /* ignore */ }
    return 's-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 10);
  }

  function getSessionId() {
    try {
      var existing = window.sessionStorage.getItem(SID_STORAGE_KEY);
      if (!existing) {
        existing = newSessionId();
        window.sessionStorage.setItem(SID_STORAGE_KEY, existing);
      }
      return existing;
    } catch (e) {
      return newSessionId(); // 사생활 보호 모드 등 sessionStorage를 못 쓰는 환경
    }
  }

  var sessionId = getSessionId();
  var page = window.location.pathname;
  var queue = [];
  var flushTimer = null;

  // ---------------------------------------------------------------- 전송 (non-blocking)
  function flush() {
    if (flushTimer) {
      window.clearTimeout(flushTimer);
      flushTimer = null;
    }
    if (!queue.length) {
      return;
    }
    var batch = queue.splice(0, queue.length);
    var json = JSON.stringify(batch);

    // sendBeacon: 페이지가 닫히거나 이동하는 중에도 브라우저가 요청을 이어서 보낸다.
    if (navigator.sendBeacon) {
      try {
        var blob = new Blob([json], { type: 'application/json' });
        if (navigator.sendBeacon(endpoint, blob)) {
          return;
        }
      } catch (e) { /* 아래 fallback 시도 */ }
      try {
        if (navigator.sendBeacon(endpoint, json)) { // Content-Type: text/plain
          return;
        }
      } catch (e2) { /* 아래 fallback 시도 */ }
    }

    // fallback: 응답을 기다리지 않는 keepalive fetch
    if (typeof window.fetch === 'function') {
      try {
        window.fetch(endpoint, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: json,
          keepalive: true,
          credentials: 'same-origin'
        }).catch(function () { /* 추적 실패는 화면 동작에 영향을 주지 않는다 */ });
      } catch (e3) { /* ignore */ }
    }
  }

  function enqueue(eventType, sectionName, dwellMs, metadata) {
    var event = {
      sessionId: sessionId,
      productId: productId,
      eventType: eventType
    };
    if (sectionName) {
      event.sectionName = sectionName;
    }
    if (typeof dwellMs === 'number' && isFinite(dwellMs)) {
      event.dwellMs = Math.max(0, Math.round(dwellMs));
    }
    if (metadata) {
      event.metadata = metadata;
    }
    queue.push(event);
    if (queue.length >= MAX_BATCH_SIZE) {
      flush();
    } else if (!flushTimer) {
      flushTimer = window.setTimeout(flush, FLUSH_DELAY_MS);
    }
  }

  // ---------------------------------------------------------------- 섹션 노출 + 체류 시간
  var dwell = {};        // sectionName -> { visibleSince: epoch ms | null }
  var visibleNow = {};   // sectionName -> 현재 뷰포트에 보이는 중인지
  var impressionSent = {};

  function sectionNameOf(el) {
    var name = el && el.getAttribute ? el.getAttribute('data-track-section') : null;
    return name ? name.trim() : null;
  }

  function enterSection(name) {
    var state = dwell[name] || (dwell[name] = { visibleSince: null });
    if (state.visibleSince === null) {
      state.visibleSince = Date.now();
    }
    if (!impressionSent[name]) {
      impressionSent[name] = true;
      enqueue('section_impression', name, null, { page: page });
    }
  }

  function leaveSection(name) {
    var state = dwell[name];
    if (!state || state.visibleSince === null) {
      return;
    }
    var elapsed = Date.now() - state.visibleSince;
    state.visibleSince = null;
    if (elapsed >= MIN_DWELL_MS) {
      enqueue('section_dwell_time', name, elapsed, { page: page });
    }
  }

  // 탭이 숨겨지거나 페이지를 떠날 때: 보이던 섹션들의 체류 시간을 확정하고 큐를 비운다.
  function flushOnLeave() {
    Object.keys(dwell).forEach(function (name) {
      if (dwell[name].visibleSince !== null) {
        var elapsed = Date.now() - dwell[name].visibleSince;
        dwell[name].visibleSince = null;
        if (elapsed >= MIN_DWELL_MS) {
          enqueue('section_dwell_time', name, elapsed, { page: page });
        }
      }
    });
    flush();
  }

  var sections = document.querySelectorAll('[data-track-section]');
  if (sections.length) {
    var observer = new IntersectionObserver(function (entries) {
      entries.forEach(function (entry) {
        var name = sectionNameOf(entry.target);
        if (!name) {
          return;
        }
        var visible = entry.isIntersecting && entry.intersectionRatio >= VISIBLE_RATIO;
        if (visible) {
          visibleNow[name] = true;
          enterSection(name);
        } else {
          visibleNow[name] = false;
          leaveSection(name);
        }
      });
    }, { threshold: [0, VISIBLE_RATIO, 0.25, 0.5] });

    for (var i = 0; i < sections.length; i++) {
      observer.observe(sections[i]);
    }
  }

  // 탭으로 돌아오면 여전히 보이는 섹션의 체류 타이머를 다시 시작한다.
  function resumeVisibleSections() {
    Object.keys(visibleNow).forEach(function (name) {
      if (visibleNow[name]) {
        var state = dwell[name] || (dwell[name] = { visibleSince: null });
        if (state.visibleSince === null) {
          state.visibleSince = Date.now();
        }
      }
    });
  }

  // ---------------------------------------------------------------- 클릭 이벤트 (이벤트 위임)
  var CLICKABLE_SELECTOR = '[data-track-click], a, button, input[type="submit"], input[type="button"]';

  document.addEventListener('click', function (event) {
    var target = event.target;
    if (!target || typeof target.closest !== 'function') {
      return;
    }
    var clickable = target.closest(CLICKABLE_SELECTOR);
    var sectionEl = (clickable && clickable.closest('[data-track-section]')) || target.closest('[data-track-section]');
    if (!sectionEl) {
      return;
    }
    var sectionName = sectionNameOf(sectionEl);
    if (!sectionName) {
      return;
    }
    var label = 'section';
    if (clickable) {
      label = clickable.getAttribute('data-track-click')
        || (clickable.textContent || '').trim().replace(/\s+/g, ' ').slice(0, 40)
        || clickable.tagName.toLowerCase();
    }
    enqueue('click_event', sectionName, null, { page: page, target: label });
  }, true); // capture 단계: 링크 이동/폼 제출로 페이지가 바뀌기 전에 큐에 넣는다.

  // ---------------------------------------------------------------- 퍼널 단계
  var funnelForms = document.querySelectorAll('form[data-track-funnel]');
  for (var f = 0; f < funnelForms.length; f++) {
    (function (form) {
      form.addEventListener('submit', function () {
        var step = form.getAttribute('data-track-funnel') || 'submit';
        var sectionEl = form.closest('[data-track-section]');
        var sectionName = sectionNameOf(sectionEl) || 'unknown';
        enqueue('funnel_step', sectionName, null, { page: page, step: step });
        flush(); // 폼 제출로 페이지가 이동해도 전송되도록 즉시 비운다.
      }, true);
    })(funnelForms[f]);
  }

  // ---------------------------------------------------------------- 수명주기
  window.addEventListener('pagehide', flushOnLeave);
  document.addEventListener('visibilitychange', function () {
    if (document.visibilityState === 'hidden') {
      flushOnLeave();
    } else {
      resumeVisibleSections();
    }
  });

  // 상품 상세 진입 자체를 퍼널 첫 단계(product_view)로 기록한다.
  enqueue('funnel_step', 'product_summary', null, { page: page, step: 'product_view' });
})();
