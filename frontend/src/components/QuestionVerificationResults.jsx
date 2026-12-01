import React, { useEffect, useState } from "react";
import { api } from "../api/client";

export default function QuestionVerificationResults({ sessionId }) {
  const [data, setData] = useState(null), [error, setError] = useState("");
  useEffect(() => {
    const abort = new AbortController();
    api.questionVerifications(sessionId, abort.signal).then(value => { if (!abort.signal.aborted) setData(value); })
      .catch(e => { if (!abort.signal.aborted && e.status !== 404) setError(e.status === 403 ? "같은 앨범의 진행 중인 훈련을 완료한 후 확인할 수 있습니다." : e.message); });
    return () => abort.abort();
  }, [sessionId]);
  if (error) return <p className="muted">독립 AI 검증 결과: {error}</p>;
  if (!data?.items?.length) return null;
  const selected = data.items.filter(item => item.detailsAvailable && item.detail?.selected);
  return <details className="quiz-review-details"><summary>독립 AI 검증 결과</summary>
    {!selected.length && <p>진행 중인 훈련이 있어 검증 상세가 잠겨 있습니다.</p>}
    {selected.map(item => { const result = item.detail.latestEvaluation?.detail; return <article key={item.candidateId}>
      <h3>{item.detail.question}</h3><p>{result?.status} · 관련성 {result?.relevanceScore ?? "미검증"}/5</p>
      <p>{result?.reason}</p><p className="muted">{result?.provider} · {result?.responseModel} · {result?.criteriaVersion}</p>
    </article>; })}
  </details>;
}
