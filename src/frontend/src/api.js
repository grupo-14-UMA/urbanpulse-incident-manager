import { API_URL } from './config';
import { fetch as expoFetch } from 'expo/fetch';
import { File, Paths } from 'expo-file-system';

const BASE_URL = typeof API_URL === 'string' ? API_URL.trim().replace(/\/+$/, '') : '';
const REQUEST_TIMEOUT_MS = 10000;
const PHOTO_UPLOAD_TIMEOUT_MS = 60000;
const MAX_PHOTO_DOWNLOAD_BYTES = 5 * 1024 * 1024;
const RETRY_ATTEMPTS = 3;
const RETRY_DELAYS_MS = [1000, 3000];
const RETRY_BUDGET_MS = 15000;
const CONNECTION_ERROR =
  'No se pudo conectar con UrbanPulse. Comprueba tu conexión e inténtalo de nuevo.';
const SERVER_ERROR = 'Algo ha fallado en UrbanPulse. Inténtalo de nuevo en unos minutos.';
const INVALID_CREATED_AT_ERROR = SERVER_ERROR;
let accessToken = null;
let unauthorizedHandler = null;

class ApiError extends Error {
  constructor(message, { kind = 'unexpected', status, payload, cause } = {}) {
    super(message);
    this.name = 'ApiError';
    this.kind = kind;
    this.status = status;
    this.payload = payload;
    this.cause = cause;
  }
}

function logFailure(method, path, status, startedAt, kind, attempt, cause) {
  const statusLabel = status ?? 'sin respuesta';
  const durationMs = Date.now() - startedAt;
  const causeName = typeof cause?.name === 'string' ? cause.name : '';
  const causeMessage = typeof cause?.message === 'string' ? cause.message : '';
  const causeDetail = [causeName, causeMessage]
    .filter(Boolean)
    .join(': ')
    .replace(/(?:file|ph|content):\/\/\S+/gi, '<local-file>')
    .replace(/https?:\/\/\S+/gi, '<url>')
    .slice(0, 120);
  console.warn(
    '[api] ' + method + ' ' + path + ' -> ' + statusLabel + ' (' + durationMs + ' ms, ' + kind +
      (causeDetail ? ', ' + causeDetail : '') + ', intento ' + attempt + ')',
  );
}

function getResponseErrorMessage(payload, status) {
  const message =
    (typeof payload?.message === 'string' && payload.message) ||
    (typeof payload?.detail === 'string' && payload.detail) ||
    '';
  const fieldMessages = Object.values(payload?.errors ?? {}).filter(
    (fieldMessage) => typeof fieldMessage === 'string' && fieldMessage,
  );

  return [message, ...fieldMessages].join(' ');
}

function errorForResponse(payload, status, preserveUnauthorizedMessage) {
  if (status === 401) {
    if (preserveUnauthorizedMessage) {
      return new ApiError(getResponseErrorMessage(payload, status), { kind: 'unauthorized', status, payload });
    }
    return new ApiError('Tu sesión ha caducado. Vuelve a iniciar sesión.', { kind: 'unauthorized', status, payload });
  }
  if (status === 403) {
    return new ApiError('No tienes permiso para hacer esto.', { kind: 'forbidden', status, payload });
  }
  if (status >= 500) {
    // A 503 of the backend says which service is unavailable, such as the photos one.
    const message = (status === 503 && getResponseErrorMessage(payload, status)) || SERVER_ERROR;
    return new ApiError(message, { kind: 'server', status, payload });
  }
  if (status === 404) {
    return new ApiError(getResponseErrorMessage(payload, status) || 'Esta incidencia no existe.', { kind: 'notFound', status, payload });
  }
  if (status === 413) {
    return new ApiError(
      'La foto supera el límite de 5 MB. Selecciona otra imagen o reduce su tamaño.',
      { kind: 'invalid', status, payload },
    );
  }
  return new ApiError(getResponseErrorMessage(payload, status) || 'Revisa los datos e inténtalo de nuevo.', {
    kind: 'invalid',
    status,
    payload,
  });
}

function isRetryable(error) {
  return error?.kind === 'connection' || (error?.kind === 'server' && [502, 503, 504].includes(error.status));
}

export function canRetryRead(error) {
  return ['connection', 'server', 'unexpected'].includes(error?.kind);
}

function retryDelay(attempt) {
  const baseDelay = RETRY_DELAYS_MS[attempt - 1];
  return baseDelay * (0.5 + Math.random());
}

export function setAccessToken(token) {
  accessToken = typeof token === 'string' && token ? token : null;
}

export function setUnauthorizedHandler(handler) {
  unauthorizedHandler = typeof handler === 'function' ? handler : null;
}

async function requestOnce(
  path,
  {
    method = 'GET',
    body,
    formData,
    fetchImpl = fetch,
    signal: requestSignal,
    timeoutMs = REQUEST_TIMEOUT_MS,
    authenticated = true,
    handleUnauthorized = true,
    preserveUnauthorizedMessage = false,
  } = {},
  attempt,
) {
  if (!BASE_URL) {
    const error = new ApiError(CONNECTION_ERROR, { kind: 'connection' });
    logFailure(method, path, undefined, Date.now(), error.kind, attempt);
    throw error;
  }

  const startedAt = Date.now();
  let response;
  let responseText;
  const controller = new AbortController();
  let timeout;
  let timedOut = false;
  const abortFromRequest = () => controller.abort();
  try {
    if (requestSignal?.aborted) {
      controller.abort();
    } else {
      requestSignal?.addEventListener('abort', abortFromRequest, { once: true });
    }
    timeout = setTimeout(() => {
      timedOut = true;
      controller.abort();
    }, timeoutMs);
    response = await fetchImpl(BASE_URL + path, {
      method,
      headers: {
        Accept: 'application/json',
        ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
        ...(authenticated && accessToken ? { Authorization: 'Bearer ' + accessToken } : {}),
      },
      ...(formData !== undefined
        ? { body: formData }
        : body === undefined
          ? {}
          : { body: JSON.stringify(body) }),
      signal: controller.signal,
    });
    responseText = await response.text();
  } catch (cause) {
    if (requestSignal?.aborted && !timedOut) {
      throw cause;
    }
    const error = new ApiError(CONNECTION_ERROR, { kind: 'connection', cause });
    logFailure(method, path, undefined, startedAt, timedOut ? 'timeout' : 'connection', attempt, cause);
    throw error;
  } finally {
    clearTimeout(timeout);
    requestSignal?.removeEventListener('abort', abortFromRequest);
  }

  let payload = null;
  if (responseText) {
    try {
      payload = JSON.parse(responseText);
    } catch {
      if (response.ok) {
        const error = new ApiError(SERVER_ERROR, {
          status: response.status,
        });
        logFailure(method, path, response.status, startedAt, 'unexpected', attempt);
        throw error;
      }
    }
  }

  if (!response.ok) {
    const error = errorForResponse(payload, response.status, preserveUnauthorizedMessage);
    logFailure(method, path, response.status, startedAt, error.kind, attempt);
    if (response.status === 401 && handleUnauthorized && unauthorizedHandler) {
      void unauthorizedHandler();
    }
    throw error;
  }

  return payload;
}

async function request(path, options = {}) {
  const method = options.method ?? 'GET';
  if (!BASE_URL) {
    return requestOnce(path, options, 1);
  }
  const startedAt = Date.now();
  let attempt = 1;
  while (true) {
    try {
      return await requestOnce(path, options, attempt);
    } catch (error) {
      const canRetry = method === 'GET' && attempt < RETRY_ATTEMPTS && isRetryable(error);
      const delay = canRetry ? retryDelay(attempt) : 0;
      if (!canRetry || options.signal?.aborted || Date.now() - startedAt + delay >= RETRY_BUDGET_MS) {
        throw error;
      }
      await new Promise((resolve) => setTimeout(resolve, delay));
      attempt += 1;
    }
  }
}

export async function register({ name, email, password }) {
  return request('/api/auth/register', { method: 'POST', body: { name, email, password }, authenticated: false, handleUnauthorized: false });
}

export async function login({ email, password }) {
  return request('/api/auth/login', {
    method: 'POST',
    body: { email, password },
    authenticated: false,
    handleUnauthorized: false,
    preserveUnauthorizedMessage: true,
  });
}

export async function refresh() {
  return request('/api/auth/refresh', { method: 'POST' });
}

function validateCreatedAt(createdAt) {
  if (typeof createdAt !== 'string' || Number.isNaN(new Date(createdAt).getTime())) {
    throw new ApiError(INVALID_CREATED_AT_ERROR, { kind: 'unexpected' });
  }
}

function expectIncident(incident) {
  if (!incident || typeof incident !== 'object' || Array.isArray(incident)) {
    throw new ApiError(SERVER_ERROR, { kind: 'unexpected' });
  }

  validateCreatedAt(incident.createdAt);
  return incident;
}

function expectArray(payload) {
  if (!Array.isArray(payload)) {
    throw new ApiError(SERVER_ERROR, { kind: 'unexpected' });
  }
  return payload;
}

export async function getCategories() {
  return expectArray(await request('/api/categories'));
}

export async function getIncidentsWithinBounds(bounds, { signal, status, priority } = {}) {
  const query = [
    ['west', bounds.west],
    ['south', bounds.south],
    ['east', bounds.east],
    ['north', bounds.north],
    ...(status ? [['status', status]] : []),
    ...(priority ? [['priority', priority]] : []),
  ]
    .map(([name, value]) => `${name}=${encodeURIComponent(String(value))}`)
    .join('&');
  const payload = await request(`/api/incidents/map?${query}`, { signal });
  if (!payload || !Array.isArray(payload.incidents) || typeof payload.truncated !== 'boolean') {
    throw new ApiError('El backend devolvió un resultado de mapa no válido.');
  }
  return {
    incidents: payload.incidents.map(expectIncident),
    truncated: payload.truncated,
  };
}

export async function getDashboardIndicators(filters = {}, { signal } = {}) {
  const query = Object.entries(filters)
    .filter(([, value]) => value !== undefined && value !== null && value !== '')
    .map(([name, value]) => `${encodeURIComponent(name)}=${encodeURIComponent(String(value))}`)
    .join('&');
  const payload = await request(`/api/dashboard/indicators${query ? '?' + query : ''}`, { signal });
  if (!payload || !Array.isArray(payload.byStatus) || typeof payload.resolvedInPeriod !== 'number' ||
      !Array.isArray(payload.byCategory)) {
    throw new ApiError(SERVER_ERROR, { kind: 'unexpected' });
  }
  return payload;
}

export async function getIncident(id) {
  const incident = await request('/api/incidents/' + encodeURIComponent(String(id)));
  return expectIncident(incident);
}

export async function getNearbyIncidents({ latitude, longitude, signal } = {}) {
  const query = `latitude=${encodeURIComponent(String(latitude))}&longitude=${encodeURIComponent(String(longitude))}`;
  const payload = await request(`/api/incidents/nearby?${query}`, { signal });
  if (!Array.isArray(payload) || payload.length > 10) {
    throw new ApiError(SERVER_ERROR, { kind: 'unexpected' });
  }
  return payload.map((incident) => {
    if (!incident || typeof incident.id !== 'string' || typeof incident.title !== 'string' ||
        typeof incident.status !== 'string' || !Number.isInteger(incident.reportCount) ||
        typeof incident.reportedByMe !== 'boolean' ||
        (incident.reportedByMe && typeof incident.ownReportId !== 'string')) {
      throw new ApiError(SERVER_ERROR, { kind: 'unexpected' });
    }
    return incident;
  });
}

export async function getMyReports({ page = 0, size = 20, signal } = {}) {
  const query = `page=${encodeURIComponent(String(page))}&size=${encodeURIComponent(String(size))}`;
  const payload = await request(`/api/reports/mine?${query}`, { signal });
  if (!Array.isArray(payload?.reports) || payload.page !== page || payload.size !== size ||
      typeof payload.hasMore !== 'boolean') {
    throw new ApiError(SERVER_ERROR, { kind: 'unexpected' });
  }
  return payload;
}

export async function getReport(id) {
  const report = await request(`/api/reports/${encodeURIComponent(String(id))}`);
  if (!report || typeof report !== 'object' || !report.id || !report.incidentId || !Array.isArray(report.photos)) {
    throw new ApiError(SERVER_ERROR, { kind: 'unexpected' });
  }
  return report;
}

export async function getIncidentHistory(id) {
  return expectArray(await request('/api/incidents/' + encodeURIComponent(String(id)) + '/history'));
}

export async function getAssignedIncidents({ page = 0, size = 20 } = {}) {
	const payload = await request(`/api/incidents/assigned?page=${page}&size=${size}`);
	if (!payload || !Array.isArray(payload.incidents) || typeof payload.hasMore !== 'boolean') {
		throw new ApiError(SERVER_ERROR, { kind: 'unexpected' });
	}
	return {
		...payload,
		incidents: payload.incidents.map(expectIncident),
	};
}

export async function startIncident(id) {
	return expectIncident(await request(`/api/incidents/${encodeURIComponent(String(id))}/start`, { method: 'POST' }));
}

export async function resolveIncident(id, note) {
	return expectIncident(await request(`/api/incidents/${encodeURIComponent(String(id))}/resolve`, {
		method: 'POST',
		body: { note },
	}));
}

export async function submitReport({ id, title, description, latitude, longitude, categoryId, incidentId }) {
  const body = { id, title, description, latitude, longitude };
  if (categoryId !== null && categoryId !== undefined) {
    body.categoryId = categoryId;
  }
  if (incidentId) body.incidentId = incidentId;
  const report = await request('/api/reports', { method: 'POST', body });
  if (!report || typeof report.id !== 'string' || typeof report.incidentId !== 'string') {
    throw new ApiError(SERVER_ERROR, { kind: 'unexpected' });
  }
  return report;
}

export async function uploadReportPhoto(reportId, photo) {
  const file = new File(photo.uri);
  const formData = new FormData();
  formData.append('photos', file);

  const payload = await request(
    '/api/reports/' + encodeURIComponent(String(reportId)) + '/photos',
    { method: 'POST', formData, fetchImpl: expoFetch, timeoutMs: PHOTO_UPLOAD_TIMEOUT_MS },
  );
  const uploaded = Array.isArray(payload) ? payload[0] : null;
  if (!uploaded || typeof uploaded !== 'object' || typeof uploaded.url !== 'string') {
    throw new ApiError(SERVER_ERROR, { kind: 'unexpected' });
  }
  return uploaded;
}

export async function uploadIncidentPhoto(incidentId, photo) {
  const file = new File(photo.uri);
  const formData = new FormData();
  formData.append('photos', file);
  const payload = await request(
    `/api/incidents/${encodeURIComponent(String(incidentId))}/photos`,
    { method: 'POST', formData, fetchImpl: expoFetch, timeoutMs: PHOTO_UPLOAD_TIMEOUT_MS },
  );
  const uploaded = Array.isArray(payload) ? payload[0] : null;
  if (!uploaded || typeof uploaded !== 'object' || typeof uploaded.url !== 'string') {
    throw new ApiError(SERVER_ERROR, { kind: 'unexpected' });
  }
  return uploaded;
}

export function getIncidentPhotoSource(photoUrl) {
  if (typeof photoUrl !== 'string' || !photoUrl.trim() || !BASE_URL) {
    return null;
  }
  const trimmed = photoUrl.trim();
  const isAbsolute = /^https?:\/\//i.test(trimmed);
  const uri = isAbsolute
    ? trimmed
    : BASE_URL + (trimmed.startsWith('/') ? trimmed : '/' + trimmed);
  if (isAbsolute) {
    try {
      if (new URL(uri).origin !== new URL(BASE_URL).origin) {
        return null;
      }
    } catch {
      return null;
    }
  }
  return {
    uri,
    ...(accessToken ? { headers: { Authorization: 'Bearer ' + accessToken } } : {}),
  };
}

export async function downloadIncidentPhoto(photoUrl, { signal } = {}) {
  const source = getIncidentPhotoSource(photoUrl);
  if (!source) {
    throw new ApiError('La referencia de la foto no es válida.', { kind: 'unexpected' });
  }

  const path = photoUrl.trim().replace(/^https?:\/\/[^/]+/i, '').split('?', 1)[0];
  const startedAt = Date.now();
  const accept = 'image/jpeg, image/png, image/webp';
  let response;
  let fromStorage = false;
  try {
    response = await expoFetch(source.uri, {
      method: 'GET',
      headers: { Accept: accept, ...(source.headers ?? {}) },
      redirect: 'manual',
      signal,
    });
    const location = response.status === 302 ? response.headers.get('location') : null;
    if (location) {
      // Followed by hand so that the session token never reaches the photo storage.
      fromStorage = true;
      response = await expoFetch(location, {
        method: 'GET',
        headers: { Accept: accept },
        credentials: 'omit',
        signal,
      });
    }
  } catch (cause) {
    if (signal?.aborted) {
      throw cause;
    }
    const error = new ApiError(CONNECTION_ERROR, { kind: 'connection', cause });
    logFailure('GET', path, undefined, startedAt, error.kind, 1, cause);
    throw error;
  }

  if (!response.ok) {
    // A 401 or 403 of the storage is about the signed URL, not about the user's session.
    const error = fromStorage
      ? new ApiError(SERVER_ERROR, { kind: 'server', status: response.status })
      : errorForResponse(null, response.status, false);
    logFailure('GET', path, response.status, startedAt, error.kind, 1);
    if (!fromStorage && response.status === 401 && unauthorizedHandler) {
      void unauthorizedHandler();
    }
    throw error;
  }

  const contentType = (response.headers.get('content-type') ?? '').split(';', 1)[0].trim().toLowerCase();
  const extensions = {
    'image/jpeg': 'jpg',
    'image/png': 'png',
    'image/webp': 'webp',
  };
  const extension = extensions[contentType];
  if (!extension) {
    throw new ApiError('El servidor devolvió una foto en un formato no compatible.', { kind: 'unexpected' });
  }
  const declaredSize = Number(response.headers.get('content-length'));
  if (Number.isFinite(declaredSize) && declaredSize > MAX_PHOTO_DOWNLOAD_BYTES) {
    throw new ApiError('La foto guardada supera el límite de 5 MB.', { kind: 'unexpected' });
  }

  let content;
  try {
    content = await response.arrayBuffer();
  } catch (cause) {
    throw new ApiError('No se pudo recibir la foto completa.', { kind: 'connection', cause });
  }
  if (!content.byteLength) {
    throw new ApiError('El servidor devolvió una foto vacía.', { kind: 'unexpected' });
  }
  if (content.byteLength > MAX_PHOTO_DOWNLOAD_BYTES) {
    throw new ApiError('La foto guardada supera el límite de 5 MB.', { kind: 'unexpected' });
  }
  console.info(`[photos] Descarga recibida: ${contentType}, ${content.byteLength} bytes.`);

  const filename = `urbanpulse-incident-photo-${Date.now()}-${Math.random().toString(36).slice(2)}.${extension}`;
  const file = new File(Paths.cache, filename);
  try {
    file.create({ overwrite: true });
    await file.write(content);
    console.info('[photos] Copia temporal de la foto preparada.');
    return file;
  } catch (cause) {
    const causeName = typeof cause?.name === 'string' ? cause.name : 'Error';
    console.warn(`[photos] No se pudo escribir la copia temporal (${causeName}).`);
    try {
      file.delete();
    } catch {
      // The file may not have been created.
    }
    throw new ApiError('No se pudo preparar la foto para mostrarla.', { kind: 'unexpected', cause });
  }
}
