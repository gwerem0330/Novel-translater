/* WebView 크롤링 브릿지 (index.html 아래쪽에 빌드 시 자동으로 끼워 넣어집니다)
 * - 기존 race()(네이티브 HTTP → 프록시) 가 모두 실패하면 안드로이드 WebView(WebFetch 플러그인)로 재시도
 * - 한 번 WebView로 성공한 사이트는 다음부터 WebView를 먼저 사용(7일)
 * - 봇 확인(캡차)에 막히면, 사용자가 직접 연 회차에 한해 전체화면 WebView로 직접 통과하게 함
 *   (다음화 미리 번역 같은 백그라운드 작업에서는 화면을 띄우지 않음)
 */
(function () {
  const WF_KEY = 'wfHosts', WF_TTL = 7 * 864e5;
  const wfHost = u => { try { return new URL(u).hostname } catch { return '' } };
  const wfMap = () => { try { return JSON.parse(localStorage[WF_KEY] || '{}') } catch { return {} } };
  const wfMark = h => { if (!h) return; const o = wfMap(); o[h] = Date.now(); try { localStorage[WF_KEY] = JSON.stringify(o) } catch { } };
  const wfKnown = h => { const t = wfMap()[h]; return !!t && Date.now() - t < WF_TTL };

  /* 사용자가 직접 연 URL만 기록 → 이때만 캡차 화면(visible)을 띄울 수 있음 */
  const USER = new Set();
  const _openUrl = openUrl;
  openUrl = function (url) {
    const k = nu(url), k2 = normUrl(k);
    USER.add(k); USER.add(k2);
    const done = () => { USER.delete(k); USER.delete(k2) };
    const p = _openUrl.apply(this, arguments);
    p.then(done, done);
    return p;
  };

  async function wfParse(url, parse, visible) {
    const p = plug('WebFetch');
    if (!p || !p.fetch) throw new Error('WebFetch 플러그인을 찾지 못했습니다 (앱 빌드에 포함되지 않음)');
    const r = await p.fetch({ url, visible, id: 'wf' + Date.now() + Math.random().toString(36).slice(2, 6) });
    const html = (r && r.html) || '';
    if (isBad(html)) {
      const e = new Error('WebView: 차단/인증 페이지 또는 빈 응답 (' + html.length + '자)');
      e.code = BADRE.test(html) ? 'CHALLENGE' : 'EMPTY';
      throw e;
    }
    const o = parse(html);
    logE('크롤링', '성공: WebView' + (visible ? '(직접 인증)' : ''), { url, 글자수: o.text.length }, 'info');
    return o;
  }

  async function wfRun(url, parse, interactive) {
    let o;
    try {
      o = await wfParse(url, parse, false);
    } catch (e) {
      if (e && e.code === 'CANCELED') throw e;
      if (!(interactive && e && e.code === 'CHALLENGE')) throw e;
      toast('🛡 보안 확인이 필요합니다. 화면의 확인(캡차)을 통과해 주세요');
      try {
        o = await wfParse(url, parse, true);
      } catch (e2) {
        if (e2 && e2.code === 'CANCELED') throw new Error('보안 확인이 취소되었습니다');
        throw e2;
      }
    }
    wfMark(wfHost(url));
    return o;
  }

  const _race = race;
  race = async function (url, parse) {
    if (!isNat()) return _race(url, parse);
    const h = wfHost(url), interactive = USER.has(url) || USER.has(nu(url));
    const known = wfKnown(h);
    if (known) {
      try { return await wfRun(url, parse, interactive) }
      catch (e) {
        if (/취소/.test((e && e.message) || '')) throw e;
        logE('WebView 크롤링', e, { url }, 'warn');
      }
    }
    try {
      return await _race(url, parse);
    } catch (e0) {
      if (known) throw e0; /* 이미 WebView를 먼저 시도했음 */
      try {
        return await wfRun(url, parse, interactive);
      } catch (e1) {
        if (/취소/.test((e1 && e1.message) || '')) throw e1;
        throw new Error(((e0 && e0.message) || e0) + ' / WebView: ' + ((e1 && e1.message) || e1));
      }
    }
  };
})();
