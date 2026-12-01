import { validateUploadSizes } from './uploadLimits';

const configuredUrl =
  import.meta.env.VITE_API_BASE_URL || "http://localhost:18080";

// The local browser can resolve localhost while a loopback address may be blocked
// by the embedded browser's network isolation. Normalize old local env values.
export const API_BASE_URL = configuredUrl
  .replace("http://127.0.0.1:18080", "http://localhost:18080")
  .replace(/\/+$/, "");

const STORAGE_KEY = "memory-recall-session";
let current = readSession();

function readSession() {
  try {
    const value = JSON.parse(sessionStorage.getItem(STORAGE_KEY));

    if (
      typeof value?.accessToken === "string" &&
      Number.isFinite(value?.expiresAt) &&
      value.expiresAt > Date.now()
    ) {
      return value;
    }

    sessionStorage.removeItem(STORAGE_KEY);
  } catch {
    /* Invalid or unavailable browser storage */
  }

  return null;
}

export function session() {
  return current;
}

export function clearSession() {
  current = null;

  try {
    sessionStorage.removeItem(STORAGE_KEY);
  } catch {
    /* Memory is still cleared */
  }

  window.dispatchEvent(new Event("auth-change"));
}

export function saveSession(response) {
  if (
    !response.accessToken ||
    response.tokenType !== "Bearer" ||
    !(response.expiresIn > 0)
  ) {
    throw new Error("로그인 응답을 확인할 수 없습니다.");
  }

  const payload = JSON.parse(
    atob(
      response.accessToken
        .split(".")[1]
        .replace(/-/g, "+")
        .replace(/_/g, "/"),
    ),
  );

  current = {
    accessToken: response.accessToken,
    expiresAt: Math.min(
      payload.exp * 1000,
      Date.now() + response.expiresIn * 1000,
    ),
  };

  if (!Number.isFinite(current.expiresAt)) {
    current = null;
    throw new Error("토큰 만료시간이 올바르지 않습니다.");
  }

  try {
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify(current));
  } catch {
    /* In-memory login works even if storage is disabled */
  }

  window.dispatchEvent(new Event("auth-change"));
}

export function expireSession() {
  clearSession();
  window.dispatchEvent(new Event("auth-expired"));
}

export class ApiError extends Error {
  constructor(status, body) {
    super(body?.message || "요청을 처리하지 못했습니다.");
    this.status = status;
    this.code = body?.code;
    this.fields = body?.fieldErrors || {};
  }
}

export async function request(
  path,
  { method = "GET", body, authenticated = true, signal } = {},
) {
  const token = authenticated ? current?.accessToken : null;

  if (authenticated && (!token || current.expiresAt <= Date.now())) {
    expireSession();

    throw new ApiError(401, {
      message: "다시 로그인해주세요.",
    });
  }

  let response;

  try {
    response = await fetch(API_BASE_URL + path, {
      method,
      signal,
      cache: "no-store",
      credentials: "omit",
      headers: {
        ...(body ? { "Content-Type": "application/json" } : {}),
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      ...(body ? { body: JSON.stringify(body) } : {}),
    });
  } catch (error) {
    if (error.name === "AbortError") throw error;

    throw new Error(
      "서버에 연결할 수 없습니다. 네트워크와 서버 실행 상태를 확인해주세요.",
    );
  }

  const text = await response.text();
  let data = {};

  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    if (response.ok) {
      throw new Error(
        "서버 응답이 JSON 형식이 아닙니다. API 서버 주소를 확인해주세요.",
      );
    }

    data = {
      message:
        "서버 응답을 확인할 수 없습니다. 잠시 후 다시 시도해주세요.",
    };
  }

  if (!response.ok) {
    if (
      response.status === 401 &&
      authenticated &&
      current?.accessToken === token
    ) {
      expireSession();
    }

    throw new ApiError(response.status, data || {});
  }

  return data;
}

async function photoImage(albumId, photoId, signal) {
  const token = current?.accessToken;

  if (!token || current.expiresAt <= Date.now()) {
    expireSession();

    throw new ApiError(401, {
      message: "다시 로그인해주세요.",
    });
  }

  let response;

  try {
    response = await fetch(
      `${API_BASE_URL}/api/albums/${encodeURIComponent(albumId)}/photos/${encodeURIComponent(photoId)}/image`,
      {
        method: "GET",
        signal,
        cache: "no-store",
        credentials: "omit",
        headers: {
          Authorization: `Bearer ${token}`,
        },
      },
    );
  } catch (error) {
    if (error.name === "AbortError") throw error;

    throw new Error(
      "사진을 불러오는 중 서버에 연결할 수 없습니다.",
    );
  }

  if (!response.ok) {
    if (
      response.status === 401 &&
      current?.accessToken === token
    ) {
      expireSession();
    }

    let data = null;

    try {
      data = await response.json();
    } catch {
      data = null;
    }

    throw new ApiError(
      response.status,
      data || {
        message: "사진을 불러오지 못했습니다.",
      },
    );
  }

  return response.blob();
}

async function uploadPhotos(albumId, files) {
  if (!albumId) throw new Error("사진을 업로드할 앨범을 먼저 선택해주세요.");
  const sizeError = validateUploadSizes(Array.from(files));
  if (sizeError) throw new Error(sizeError);
  const token = current?.accessToken;

  if (!token || current.expiresAt <= Date.now()) {
    expireSession();

    throw new ApiError(401, {
      message: "다시 로그인해주세요.",
    });
  }

  const formData = new FormData();

  for (const file of files) {
    formData.append("files", file);
  }

  let response;
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 30000);

  try {
    response = await fetch(
      `${API_BASE_URL}/api/albums/${encodeURIComponent(albumId)}/photos`,
      {
        method: "POST",
        headers: {
          Authorization: `Bearer ${token}`,
        },
        signal: controller.signal,
        body: formData,
      },
    );
  } catch (error) {
    if (error.name === "AbortError") {
      throw new Error("사진 업로드가 30초 안에 완료되지 않았습니다. 사진 수나 파일 크기를 줄여 다시 시도해주세요.");
    }
    throw new Error(
      "사진 업로드 중 서버에 연결할 수 없습니다.",
    );
  } finally {
    clearTimeout(timeout);
  }

  const text = await response.text();
  let data = null;

  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = null;
  }

  if (!response.ok) {
    if (
      response.status === 401 &&
      current?.accessToken === token
    ) {
      expireSession();
    }

    throw new ApiError(response.status, response.status === 413
      ? { message: data?.message || "업로드 용량 제한을 초과했습니다. 사진 크기나 선택한 사진 수를 줄여 다시 시도해주세요." }
      : data || { message: "사진 업로드에 실패했습니다." });
  }

  return data;
}

export const api = {
  delayedRecalls: (signal, albumId) => request(`/api/users/me/delayed-recalls${albumId ? `?albumId=${encodeURIComponent(albumId)}` : ''}`, { signal }),
  delayedForSession: (id, signal) => request(`/api/users/me/training-sessions/${encodeURIComponent(id)}/delayed-recall`, { signal }),
  enrollDelayed: (id, body) => request(`/api/users/me/training-sessions/${encodeURIComponent(id)}/delayed-recall`, { method: 'POST', body }),
  delayedDetail: (id, signal) => request(`/api/users/me/delayed-recalls/${encodeURIComponent(id)}`, { signal }),
  startDelayed: (id) => request(`/api/users/me/delayed-recalls/${encodeURIComponent(id)}/start`, { method: 'POST' }),
  saveDelayed: (id, body) => request(`/api/users/me/delayed-recalls/${encodeURIComponent(id)}/draft`, { method: 'PATCH', body }),
  submitDelayed: (id, body) => request(`/api/users/me/delayed-recalls/${encodeURIComponent(id)}/submit`, { method: 'POST', body }),
  gradeDelayed: (id) => request(`/api/users/me/delayed-recalls/${encodeURIComponent(id)}/grade`, { method: 'POST' }),
  submitRecall: (id, answers) => request(`/api/users/me/training-sessions/${encodeURIComponent(id)}/answers`, { method: "POST", body: { answers } }),
  feedback: (id) => request(`/api/users/me/training-sessions/${encodeURIComponent(id)}/feedback`, { method: "POST" }),
  retrain: (id, requestId) => request(`/api/users/me/training-sessions/${encodeURIComponent(id)}/retrain`, { method: "POST", body: { requestId } }),
  photoSessions: (photoId, page, signal) => request(`/api/users/me/training-sessions?photoId=${encodeURIComponent(photoId)}&page=${page}&size=6`, { signal }),
  signup: (body) =>
    request("/api/auth/signup", {
      method: "POST",
      body,
      authenticated: false,
    }),

  login: (body) =>
    request("/api/auth/login", {
      method: "POST",
      body,
      authenticated: false,
    }),

  logout: () =>
    request("/api/auth/logout", {
      method: "POST",
    }),

  me: (signal) =>
    request("/api/users/me", {
      signal,
    }),

  // 앨범
  albums: (signal) =>
    request("/api/albums", {
      signal,
    }),

  createAlbum: (title) =>
    request("/api/albums", {
      method: "POST",
      body: { title },
    }),

    //앨범 이름 변경
  updateAlbumTitle: (albumId, title) =>
    request(`/api/albums/${encodeURIComponent(albumId)} `,
    {
        method: "PATCH",
        body: { title },
    },
    ),

  deleteAlbum: (albumId) =>
    request(
      `/api/albums/${encodeURIComponent(albumId)}`,
      {
        method: "DELETE",
      },
    ),

  album: (albumId, signal) =>
    request(
      `/api/albums/${encodeURIComponent(albumId)}`,
      {
        signal,
      },
    ),

  // 특정 앨범의 사진 목록
  albumPhotos: (albumId, signal) =>
    request(
      `/api/albums/${encodeURIComponent(albumId)}/photos`,
      {
        signal,
      },
    ),

  photo: (albumId, photoId, signal) =>
    request(
      `/api/albums/${encodeURIComponent(albumId)}/photos/${encodeURIComponent(photoId)}`,
      {
        signal,
      },
    ),

  uploadPhotos,
  photoImage,

  analyzePhoto: (albumId, photoId) =>
    request(
      `/api/albums/${encodeURIComponent(albumId)}/photos/${encodeURIComponent(photoId)}/analyze`,
      {
        method: "POST",
      },
    ),
  generateAlbumQuestions: (albumId) =>
    request(
      `/api/albums/${encodeURIComponent(albumId)}/questions/generate`,
      { method: "POST" },
    ),
  verificationCapabilities: (albumId, signal) => request(`/api/albums/${encodeURIComponent(albumId)}/question-verification-capabilities`, { signal }),
  verificationConsent: (albumId, signal) => request(`/api/albums/${encodeURIComponent(albumId)}/verification-consent`, { signal }),
  grantVerificationConsent: (albumId, body) => request(`/api/albums/${encodeURIComponent(albumId)}/verification-consent`, { method: "POST", body }),
  revokeVerificationConsent: (albumId, id) => request(`/api/albums/${encodeURIComponent(albumId)}/verification-consent/${encodeURIComponent(id)}`, { method: "DELETE" }),
  verificationConfirmation: (albumId, photoId, signal) => request(`/api/albums/${encodeURIComponent(albumId)}/photos/${encodeURIComponent(photoId)}/verification-confirmation`, { signal }),
  saveVerificationConfirmation: (albumId, photoId, body) => request(`/api/albums/${encodeURIComponent(albumId)}/photos/${encodeURIComponent(photoId)}/verification-confirmation`, { method: "PUT", body }),
  withdrawVerificationConfirmation: (albumId, photoId, revision) => request(`/api/albums/${encodeURIComponent(albumId)}/photos/${encodeURIComponent(photoId)}/verification-confirmation?expectedRevision=${revision}`, { method: "DELETE" }),
  startVerifiedQuestions: (albumId, requestId) => request(`/api/albums/${encodeURIComponent(albumId)}/question-generation-jobs`, { method: "POST", body: { requestId } }),
  verifiedQuestionProgress: (albumId, job, signal) => request(`/api/albums/${encodeURIComponent(albumId)}/question-generation-jobs/${encodeURIComponent(job)}`, { signal }),
  questionVerifications: (sessionId, signal) => request(`/api/users/me/training-sessions/${encodeURIComponent(sessionId)}/question-verifications`, { signal }),
  resetAlbumQuestions: (albumId) =>
    request(
      `/api/albums/${encodeURIComponent(albumId)}/questions`,
      { method: "DELETE" },
    ),

  // 사진 한 장 삭제
  deletePhoto: (albumId, photoId) =>
    request(
      `/api/albums/${encodeURIComponent(albumId)}/photos/${encodeURIComponent(photoId)}`,
      {
        method: "DELETE",
      },
    ),

  // 선택한 사진 여러 장 삭제
  deleteSelectedPhotos: (albumId, photoIds) =>
    request(
      `/api/albums/${encodeURIComponent(albumId)}/photos`,
      {
        method: "DELETE",
        body: { photoIds },
      },
    ),

  // 전체 사용자 사진
  photos: (page = 0, signal) =>
    request(
      `/api/users/me/photos?page=${page}&size=6`,
      {
        signal,
      },
    ),

  sessions: (page = 0, signal, size = 6) =>
    request(
      `/api/users/me/training-sessions?page=${page}&size=${size}`,
      {
        signal,
      },
    ),

  detail: (id, signal) =>
    request(
      `/api/users/me/training-sessions/${encodeURIComponent(id)}`,
      {
        signal,
      },
    ),
  submitQuiz: (id, answers) =>
    request(
      `/api/users/me/training-sessions/${encodeURIComponent(id)}/submit`,
      {
        method: "POST",
        body: { answers },
      },
    ),
};
