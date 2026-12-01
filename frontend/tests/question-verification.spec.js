import { test, expect } from "@playwright/test";

async function setup(page, { enabled = true, terminal = "INSUFFICIENT_QUESTIONS", completed = false } = {}) {
  const token = `test.${Buffer.from(JSON.stringify({ exp: Math.floor(Date.now()/1000)+3600 })).toString("base64url")}.test`;
  await page.addInitScript(token => sessionStorage.setItem("memory-recall-session", JSON.stringify({ accessToken: token, expiresAt: Date.now()+3600000 })), token);
  const state = { consent: null, confirmation: null, grants: [], starts: [], legacy: 0, calls: [] };
  const photo = { id: 11, albumId: 1, originalFilename: "fixture.png", contentType: "image/png", sizeBytes: 100, aiClues: JSON.stringify({ analysisVersion: "photo-recall-v2", questionSuitability: { score: 90, sceneKey: "fixture" } }) };
  const session = { id: 5, status: completed ? "COMPLETED" : "IN_PROGRESS", startedAt: "2026-11-30T00:00:00Z", completedAt: completed ? "2026-11-30T01:00:00Z" : null, photo,
    questions: [{ id: 51, content: "사진의 대상은 무엇인가요?", type: "PHOTO_CLUE", format: "MULTIPLE_CHOICE", options: ["공원","학교","바다","집"], difficulty: "EASY", answer: completed ? { correct: true, selectedOptionIndex: 0, content: "공원", correctOption: "공원", correctOptionIndex: 0 } : null }],
    result: completed ? { correctCount: 1, incorrectCount: 0, totalCount: 1, feedbackStatus: "COMPLETED", summary: "fixture" } : null };
  await page.route("http://localhost:18080/api/**", async route => {
    const request = route.request(), path = new URL(request.url()).pathname, method = request.method(); state.calls.push(path);
    const send = json => route.fulfill({ json });
    if (path === "/api/users/me") return send({ id: 1, name: "테스트" });
    if (path === "/api/albums/1") return send({ id: 1, title: "기억 앨범", photoCount: 1 });
    if (path === "/api/albums/1/photos") return send([photo]);
    if (path === "/api/users/me/training-sessions" || path === "/api/users/me/photos/11/training-sessions") return send({ content: [], totalPages: 0, number: 0, first: true, last: true });
    if (path === "/api/users/me/delayed-recalls") return send([]);
    if (path.endsWith("/image")) return route.fulfill({ contentType: "image/png", body: Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jZuoAAAAASUVORK5CYII=", "base64") });
    if (path.endsWith("question-verification-capabilities")) return send({ enabled });
    if (path.endsWith("verification-consent")) {
      if (method === "POST") { const body = request.postDataJSON(); state.grants.push(body); state.consent = { id: 1, active: true, photoIds: [11] }; return send(state.consent); }
      return send({ provider: "OPENAI", version: "v1", noticeHash: "hash", notice: "OpenAI에 선택한 정보를 전송합니다. store=false는 완전 무보관을 보장하지 않습니다.", availableScopes: ["PHOTO_PIXELS"], consent: state.consent });
    }
    if (path.endsWith("verification-consent/1")) { state.consent = { ...state.consent, active: false }; return route.fulfill({ status: 204 }); }
    if (path.endsWith("verification-confirmation")) {
      if (method === "PUT") { state.confirmation = { ...request.postDataJSON(), revision: 1 }; return send(state.confirmation); }
      return send({ registered: !!state.confirmation, latest: state.confirmation });
    }
    if (path.endsWith("question-generation-jobs") && method === "POST") { state.starts.push(request.postDataJSON()); return send({ jobId: `job-${state.starts.length}`, status: "RUNNING", rounds: 1, verificationCalls: 1 }); }
    if (/question-generation-jobs\/job-/.test(path)) return send({ jobId: path.split("/").pop(), status: terminal, retryable: terminal !== "SUCCEEDED", sessionId: terminal === "SUCCEEDED" ? 5 : null, missing: { EASY: 0, MEDIUM: 0, HARD: 1 } });
    if (path.endsWith("questions/generate")) { state.legacy++; return send(session); }
    if (path === "/api/users/me/training-sessions/5") return send(session);
    if (path.endsWith("/retrain")) return route.fulfill({ status: 409, json: { code: "VERIFIED_RETRAIN_REQUIRED", message: "새 검증이 필요합니다." } });
    if (path.endsWith("/question-verifications")) return send({ items: [{ candidateId: "c1", detailsAvailable: true, detail: { selected: true, question: "사진의 대상은 무엇인가요?", latestEvaluation: { detail: { status: "PASS", relevanceScore: 5, reason: "직접 관찰한 근거로 확인했습니다.", provider: "OPENAI", responseModel: "mock", criteriaVersion: "v1" } } } }] });
    if (path.includes("delayed-recall")) return send({ registered: false });
    return route.fulfill({ status: 404, json: { code: "NOT_FOUND", message: "fixture route missing" } });
  });
  return state;
}

async function grant(page) {
  await page.getByRole("checkbox", { name: "사진 이미지", exact: true }).check();
  await page.getByRole("checkbox", { name: "질문·보기와 선택한 정보의 OpenAI 전송에 동의합니다." }).check();
  await page.getByRole("button", { name: "추가 검증 동의", exact: true }).click();
  await expect(page.getByText("동의 상태: 동의함 · 사진 1장")).toBeVisible();
}
test("동의는 기본 미선택이며 등록·철회할 수 있다", async ({ page }) => {
  const state = await setup(page); await page.goto("/#/albums/1");
  await expect(page.getByRole("heading", { name: "사진·질문 독립 AI 검증" })).toBeVisible();
  await expect(page.getByRole("checkbox", { name: "사진 이미지", exact: true })).not.toBeChecked();
  await expect(page.getByRole("button", { name: "추가 검증 동의", exact: true })).toBeDisabled();
  await grant(page); expect(state.grants[0].scopes).toEqual(["QUESTION_AND_OPTIONS", "PHOTO_PIXELS"]);
  await page.getByRole("button", { name: "동의 철회", exact: true }).click(); await expect(page.getByText("동의 상태: 동의하지 않음")).toBeVisible();
});
test("생성 전 확인 정보를 리비전과 함께 저장한다", async ({ page }) => {
  const state = await setup(page); await page.goto("/#/albums/1");
  await page.getByText("질문 생성 전 확인 정보 등록", { exact: true }).click();
  await page.getByLabel("확인할 사진").selectOption("11");
  await page.getByLabel("확인한 촬영 날짜").fill("2026-11-01");
  await page.getByLabel("직접 확인한 사실 (한 줄에 하나, 최대 3개)").fill("산책로를 걸었습니다.");
  await page.getByRole("checkbox", { name: "위 내용은 제가 직접 확인한 정보입니다." }).check();
  await page.getByRole("button", { name: "확인 정보 저장", exact: true }).click();
  await expect(page.getByText("확인 정보를 저장했습니다.")).toBeVisible(); expect(state.confirmation.expectedRevision).toBe(0);
});
test("검증 부족 상태와 재시도를 안내하며 기존 생성으로 우회하지 않는다", async ({ page }) => {
  const state = await setup(page); await page.goto("/#/albums/1"); await grant(page);
  await page.getByRole("button", { name: "새 퀴즈 생성·시작", exact: true }).click();
  await expect(page.getByText("검증된 10문항을 확보하지 못했습니다.")).toBeVisible(); expect(state.legacy).toBe(0);
  await page.getByRole("button", { name: "검증 다시 시도" }).click();
  await expect.poll(() => state.starts.length).toBe(2); expect(state.starts[0].requestId).not.toBe(state.starts[1].requestId);
});
test("기능 비활성화 시 기존 퀴즈 생성 경로를 유지한다", async ({ page }) => {
  const state = await setup(page, { enabled: false }); await page.goto("/#/albums/1");
  await expect(page.getByRole("heading", { name: "기억 앨범", exact: true })).toBeVisible();
  await expect(page.getByRole("heading", { name: "사진·질문 독립 AI 검증" })).toHaveCount(0);
  await page.getByRole("button", { name: "새 퀴즈 생성·시작", exact: true }).click();
  await expect.poll(() => state.legacy).toBe(1); expect(state.starts).toHaveLength(0);
});
test("훈련 완료 전에는 검증 이유 조회를 요청하지 않는다", async ({ page }) => {
  const state = await setup(page); await page.goto("/#/albums/1/quiz/5");
  await expect(page.getByRole("heading", { name: "훈련 시작 전 안내" })).toBeVisible();
  expect(state.calls.some(p => p.endsWith("/question-verifications"))).toBe(false);
  await expect(page.getByText("직접 관찰한 근거로 확인했습니다.")).toHaveCount(0);
});
test("완료 후 검증 점수와 이유를 확인한다", async ({ page }) => {
  await setup(page, { completed: true }); await page.goto("/#/albums/1/quiz/5");
  await page.getByText("독립 AI 검증 결과", { exact: true }).click();
  await expect(page.getByText("PASS · 관련성 5/5")).toBeVisible();
  await expect(page.getByText("직접 관찰한 근거로 확인했습니다.")).toBeVisible();
});
test("재훈련 우회가 거절되면 사진 보관함의 새 검증으로 안내한다", async ({ page }) => {
  await setup(page, { completed: true }); await page.goto("/#/albums/1/quiz/5");
  await page.getByRole("button", { name: "같은 사진으로 새 훈련" }).click();
  await expect(page.getByRole("link", { name: "사진 보관함에서 새 검증 시작" })).toHaveAttribute("href", "#/albums/1");
});
test("모바일 확인 정보와 동의 화면이 가로로 넘치지 않는다", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 }); await setup(page); await page.goto("/#/albums/1");
  await page.getByText("질문 생성 전 확인 정보 등록", { exact: true }).click();
  await page.getByLabel("확인할 사진").selectOption("11");
  await expect(page.getByRole("button", { name: "확인 정보 저장", exact: true })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBeTruthy();
});
