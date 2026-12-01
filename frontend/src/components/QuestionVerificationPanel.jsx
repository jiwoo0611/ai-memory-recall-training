import React, { forwardRef, useEffect, useImperativeHandle, useRef, useState } from "react";
import { api } from "../api/client";

const scopeLabels = { PHOTO_PIXELS: "사진 이미지", EXIF_DATETIME: "EXIF 촬영 시각", KAKAO_REGION: "카카오 광역 지역", USER_CONFIRMED_INFO: "직접 확인한 정보" };
const busyStatus = status => ["QUEUED", "RUNNING"].includes(status);
const jobStorage = album => `question-verification-job:${album}`;

export default forwardRef(function QuestionVerificationPanel({ albumId, photos, onBusyChange }, ref) {
  const [enabled, setEnabled] = useState(false), [policy, setPolicy] = useState(null);
  const [scopes, setScopes] = useState([]), [accepted, setAccepted] = useState(false);
  const [error, setError] = useState(""), [busy, setBusy] = useState(false), [job, setJob] = useState(null);
  const requestKey = useRef(null), mounted = useRef(true), startLock = useRef(false);
  useEffect(() => {
    mounted.current = true; const abort = new AbortController();
    api.verificationCapabilities(albumId, abort.signal).then(async caps => {
      if (abort.signal.aborted) return; setEnabled(caps.enabled === true);
      if (caps.enabled) {
        const value = await api.verificationConsent(albumId, abort.signal);
        if (!abort.signal.aborted) {
          setPolicy(value);
          try { const old = sessionStorage.getItem(jobStorage(albumId)); if (old) setJob({ jobId: old, status: "QUEUED" }); } catch { /* Storage optional */ }
        }
      }
    }).catch(e => { if (!abort.signal.aborted && e.status !== 404) setError(e.message); });
    return () => { mounted.current = false; abort.abort(); };
  }, [albumId]);
  useEffect(() => { onBusyChange?.(busy || busyStatus(job?.status)); }, [busy, job?.status, onBusyChange]);
  useEffect(() => {
    if (!job?.jobId || !busyStatus(job.status)) return;
    const abort = new AbortController(); let timer;
    async function poll() {
      try {
        const value = await api.verifiedQuestionProgress(albumId, job.jobId, abort.signal);
        if (abort.signal.aborted) return;
        setError(""); setJob(value);
        if (value.status === "SUCCEEDED" && value.sessionId) {
          try { sessionStorage.removeItem(jobStorage(albumId)); } catch { /* Optional */ }
          location.hash = `#/albums/${encodeURIComponent(albumId)}/quiz/${encodeURIComponent(value.sessionId)}`;
        } else if (busyStatus(value.status)) timer = setTimeout(poll, 1500);
        else { requestKey.current = null; try { sessionStorage.removeItem(jobStorage(albumId)); } catch { /* Optional */ } }
      } catch (e) { if (!abort.signal.aborted) { setError(e.message); timer = setTimeout(poll, 4000); } }
    }
    poll(); return () => { abort.abort(); clearTimeout(timer); };
  }, [albumId, job?.jobId, job?.status]);
  async function start() {
    if (startLock.current || busyStatus(job?.status)) return;
    if (!enabled || !policy?.consent?.active) throw new Error("OpenAI 추가 검증 안내를 읽고 전송 범위에 동의해주세요.");
    startLock.current = true; setBusy(true); setError(""); requestKey.current ||= crypto.randomUUID();
    try {
      const value = await api.startVerifiedQuestions(albumId, requestKey.current);
      if (!mounted.current) return;
      setJob(value); try { sessionStorage.setItem(jobStorage(albumId), value.jobId); } catch { /* Optional */ }
      if (value.status === "SUCCEEDED" && value.sessionId) {
        try { sessionStorage.removeItem(jobStorage(albumId)); } catch { /* Optional */ }
        location.hash = `#/albums/${encodeURIComponent(albumId)}/quiz/${encodeURIComponent(value.sessionId)}`;
      }
      if (!busyStatus(value.status)) requestKey.current = null;
    } catch (e) { if (mounted.current) setError(e.message); throw e; }
    finally { startLock.current = false; if (mounted.current) setBusy(false); }
  }
  useImperativeHandle(ref, () => ({ start }));
  async function grant() {
    setBusy(true); setError("");
    try {
      await api.grantVerificationConsent(albumId, { version: policy.version, noticeHash: policy.noticeHash, scopes: ["QUESTION_AND_OPTIONS", ...scopes], accepted });
      setPolicy(await api.verificationConsent(albumId)); setAccepted(false);
    } catch (e) { setError(e.message); } finally { setBusy(false); }
  }
  async function revoke() {
    setBusy(true); setError("");
    try { await api.revokeVerificationConsent(albumId, policy.consent.id); setPolicy(await api.verificationConsent(albumId)); }
    catch (e) { setError(e.message); } finally { setBusy(false); }
  }
  if (!enabled) return error ? <p role="alert">추가 검증 설정 확인: {error}</p> : null;
  return <section className="card question-verification-panel" aria-label="독립 AI 검증 설정">
    <h3>사진·질문 독립 AI 검증</h3>
    <p className="muted">기존 Gemini 생성과 별도로 OpenAI가 확인합니다. 통과한 문항만 쉬움 5개·보통 4개·어려움 1개로 구성합니다.</p>
    {policy && <>
      <details><summary>OpenAI 전송 동의 안내</summary><p style={{ whiteSpace: "pre-wrap" }}>{policy.notice}</p></details>
      <p>동의 상태: {policy.consent?.active ? `동의함 · 사진 ${policy.consent.photoIds.length}장` : "동의하지 않음"}</p>
      <p className="muted">새로 추가한 사진은 재동의가 필요합니다. 동의 철회는 이미 전송된 요청을 되돌리지 않으며, 기존 기록을 자동 삭제하지 않습니다.</p>
      {Object.entries(scopeLabels).map(([key, label]) => <label key={key} style={{ display: "block" }}><input type="checkbox" checked={scopes.includes(key)} disabled={busy} onChange={e => setScopes(old => e.target.checked ? [...old, key] : old.filter(v => v !== key))} />{label}</label>)}
      <label style={{ display: "block" }}><input type="checkbox" checked={accepted} disabled={busy} onChange={e => setAccepted(e.target.checked)} />질문·보기와 선택한 정보의 OpenAI 전송에 동의합니다.</label>
      <button type="button" disabled={busy || !accepted || !scopes.length} onClick={grant}>{policy.consent?.active ? "선택 범위로 재동의" : "추가 검증 동의"}</button>{" "}
      {policy.consent?.active && <button type="button" disabled={busy} onClick={revoke}>동의 철회</button>}
      <details><summary>질문 생성 전 확인 정보 등록</summary>
        <p className="muted">직접 확인한 사실만 입력하세요. 지연 회상 평가의 기준 정보와 별도로 저장하며, Gemini 생성 입력에는 추가하지 않습니다.</p>
        <ConfirmationEditor albumId={albumId} photos={photos} />
      </details>
    </>}
    {job && <div aria-live="polite"><p role="status">{busyStatus(job.status) ? `검증 진행 중 · 생성 ${job.rounds || 0}/3회 · 검증 시도 ${job.verificationCalls || 0}/30회` : job.status === "SUCCEEDED" ? "검증 완료" : "검증된 10문항을 확보하지 못했습니다."}</p>
      {job.retryable && <><p>사진과 확인 정보, 전송 동의를 확인한 후 재시도하세요. 미검증 문항으로 채우지 않습니다.</p><p>부족: 쉬움 {job.missing?.EASY ?? 5} · 보통 {job.missing?.MEDIUM ?? 4} · 어려움 {job.missing?.HARD ?? 1}</p><button type="button" disabled={busy || !policy?.consent?.active} onClick={() => start().catch(() => {})}>검증 다시 시도</button></>}
    </div>}
    {error && <p role="alert">{error}</p>}
  </section>;
});

function ConfirmationEditor({ albumId, photos }) {
  const [photoId, setPhotoId] = useState(""), [revision, setRevision] = useState(0), [date, setDate] = useState(""), [region, setRegion] = useState(""), [facts, setFacts] = useState("");
  const [confirmed, setConfirmed] = useState(false), [loading, setLoading] = useState(false), [busy, setBusy] = useState(false), [message, setMessage] = useState("");
  useEffect(() => {
    setMessage(""); setConfirmed(false); if (!photoId) return;
    const abort = new AbortController(); setLoading(true);
    api.verificationConfirmation(albumId, photoId, abort.signal).then(value => {
      if (abort.signal.aborted) return; const latest = value.latest;
      setRevision(latest?.revision || 0); setDate(latest?.takenOn || ""); setRegion(latest?.region || ""); setFacts(latest?.facts?.join("\n") || "");
    }).catch(e => { if (!abort.signal.aborted) setMessage(e.message); }).finally(() => { if (!abort.signal.aborted) setLoading(false); });
    return () => abort.abort();
  }, [albumId, photoId]);
  async function save(event) {
    event.preventDefault(); setBusy(true); setMessage("");
    try { const value = await api.saveVerificationConfirmation(albumId, photoId, { expectedRevision: revision, takenOn: date || null, region: region.trim() || null, facts: facts.split("\n").map(s => s.trim()).filter(Boolean), confirmed }); setRevision(value.revision); setConfirmed(false); setMessage("확인 정보를 저장했습니다."); }
    catch (e) { setMessage(e.message); } finally { setBusy(false); }
  }
  async function withdraw() {
    setBusy(true);
    try { const value = await api.withdrawVerificationConfirmation(albumId, photoId, revision); setRevision(value.revision); setDate(""); setRegion(""); setFacts(""); setConfirmed(false); setMessage("확인 정보를 철회했습니다."); }
    catch (e) { setMessage(e.message); } finally { setBusy(false); }
  }
  return <form onSubmit={save}>
    <label>확인할 사진<select value={photoId} disabled={busy} onChange={e => setPhotoId(e.target.value)}><option value="">사진 선택</option>{photos.map(p => <option key={p.id} value={p.id}>{p.originalFilename || `사진 ${p.id}`}</option>)}</select></label>
    {photoId && <fieldset disabled={loading || busy}>
      <label>확인한 촬영 날짜<input type="date" value={date} onChange={e => setDate(e.target.value)} /></label>
      <label>확인한 지역<input value={region} maxLength={100} onChange={e => setRegion(e.target.value)} /></label>
      <label>직접 확인한 사실 (한 줄에 하나, 최대 3개)<textarea value={facts} maxLength={902} onChange={e => setFacts(e.target.value)} /></label>
      <label><input type="checkbox" checked={confirmed} onChange={e => setConfirmed(e.target.checked)} />위 내용은 제가 직접 확인한 정보입니다.</label>
      <button disabled={!confirmed || (!date && !region.trim() && !facts.trim())}>확인 정보 저장</button>{" "}<button type="button" disabled={!revision} onClick={withdraw}>확인 정보 철회</button>
    </fieldset>}
    {message && <p role="status">{message}</p>}
  </form>;
}
