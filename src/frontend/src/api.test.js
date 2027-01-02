/* global afterEach, beforeEach, describe, expect, jest, test */

jest.mock('expo/fetch', () => ({
  fetch: (...args) => global.fetch(...args),
}));

jest.mock('expo-file-system', () => ({
  File: class MockFile {
    constructor(...uris) {
      this.uri = uris.reduce((path, uri) => {
        const segment = typeof uri === 'string' ? uri : uri?.uri;
        return path ? path.replace(/\/$/, '') + '/' + segment.replace(/^\/+/, '') : segment;
      }, '');
      this.name = this.uri.split('/').pop();
      this.type = this.name.endsWith('.png') ? 'image/png' : 'image/jpeg';
      this.bytes = async () => new Uint8Array([1, 2, 3]);
    }

    create() {}

    async write(content) {
      this.content = content;
    }

    delete() {}
  },
  Paths: { cache: { uri: 'file:///cache' } },
}));

describe('mobile API client', () => {
  const apiUrl = 'http://localhost:8080';

  beforeEach(() => {
    jest.resetModules();
    process.env.EXPO_PUBLIC_API_URL = apiUrl;
    global.fetch = jest.fn();
  });

  afterEach(() => {
    jest.useRealTimers();
    delete process.env.EXPO_PUBLIC_API_URL;
  });

  test('returns the decoded payload when the backend responds successfully', async () => {
    global.fetch.mockResolvedValueOnce({
      ok: true,
      status: 200,
      text: async () => '[{"id":1,"name":"Limpieza"}]',
    });
    const { getCategories } = require('./api');

    await expect(getCategories()).resolves.toEqual([{ id: 1, name: 'Limpieza' }]);
    expect(global.fetch).toHaveBeenCalledWith(
      apiUrl + '/api/categories',
      expect.objectContaining({ method: 'GET', headers: { Accept: 'application/json' } }),
    );
  });

	 test('loads the authenticated technician assigned incidents', async () => {
		global.fetch.mockResolvedValueOnce({
			ok: true,
			status: 200,
			text: async () => JSON.stringify({
				incidents: [{ id: 42, title: 'Farola', createdAt: '2026-11-12T10:00:00Z', status: 'ASSIGNED' }],
				page: 0,
				size: 20,
				hasMore: false,
			}),
		});
		const { getAssignedIncidents } = require('./api');

		await expect(getAssignedIncidents()).resolves.toEqual(expect.objectContaining({
			incidents: [expect.objectContaining({ id: 42, title: 'Farola', status: 'ASSIGNED' })],
		}));
		expect(global.fetch).toHaveBeenCalledWith(
			apiUrl + '/api/incidents/assigned?page=0&size=20',
			expect.objectContaining({ method: 'GET' }),
		);
	 });

	test('loads the first page of the citizen incidents with the default size', async () => {
		global.fetch.mockResolvedValueOnce({
			ok: true,
			status: 200,
			text: async () => JSON.stringify({
				reports: [
					{ id: 'r42', incidentId: 'i42', title: 'Farola', incidentStatus: 'REJECTED' },
					{ id: 'r41', incidentId: 'i41', title: 'Bache', incidentStatus: 'REPORTED' },
				],
				page: 0,
				size: 20,
				hasMore: false,
			}),
		});
		const { getMyReports } = require('./api');

		await expect(getMyReports()).resolves.toEqual({
			reports: [
				expect.objectContaining({ id: 'r42', incidentStatus: 'REJECTED' }),
				expect.objectContaining({ id: 'r41', incidentStatus: 'REPORTED' }),
			],
			page: 0,
			size: 20,
			hasMore: false,
		});
		expect(global.fetch).toHaveBeenCalledWith(
			apiUrl + '/api/reports/mine?page=0&size=20',
			expect.objectContaining({ method: 'GET' }),
		);
	});

	test('sends the requested page and size of the citizen incidents', async () => {
		global.fetch.mockResolvedValueOnce({
			ok: true,
			status: 200,
			text: async () => JSON.stringify({ reports: [], page: 2, size: 50, hasMore: false }),
		});
		const { getMyReports } = require('./api');

		await expect(getMyReports({ page: 2, size: 50 })).resolves.toMatchObject({ page: 2, size: 50 });
		expect(global.fetch).toHaveBeenCalledWith(
			apiUrl + '/api/reports/mine?page=2&size=50',
			expect.objectContaining({ method: 'GET' }),
		);
	});

	test('rejects a citizen incidents response without incidents or hasMore', async () => {
		global.fetch
			.mockResolvedValueOnce({ ok: true, status: 200, text: async () => JSON.stringify({ page: 0, size: 20 }) })
			.mockResolvedValueOnce({ ok: true, status: 200, text: async () => JSON.stringify({ reports: [] }) });
		const { getMyReports } = require('./api');

		await expect(getMyReports()).rejects.toMatchObject({ kind: 'unexpected' });
		await expect(getMyReports()).rejects.toMatchObject({ kind: 'unexpected' });
	});

	test('rejects a citizen incidents response with the wrong page number', async () => {
		global.fetch.mockResolvedValueOnce({
			ok: true,
			status: 200,
			text: async () => JSON.stringify({ reports: [], page: 0, size: 20, hasMore: true }),
		});
		const { getMyReports } = require('./api');

		await expect(getMyReports({ page: 1 })).rejects.toMatchObject({ kind: 'unexpected' });
	});

	test('loads the status history of an incident', async () => {
		global.fetch.mockResolvedValueOnce({
			ok: true,
			status: 200,
			text: async () => JSON.stringify([
				{ previousStatus: null, newStatus: 'REPORTED', changedAt: '2026-11-12T10:00:00.123Z', actorRole: 'CITIZEN', note: null },
				{ previousStatus: 'REPORTED', newStatus: 'REJECTED', changedAt: '2026-11-13T10:00:00.123Z', actorRole: 'OPERATOR', note: 'Duplicada.' },
			]),
		});
		const { getIncidentHistory } = require('./api');

		await expect(getIncidentHistory(42)).resolves.toEqual([
			expect.objectContaining({ newStatus: 'REPORTED' }),
			expect.objectContaining({ newStatus: 'REJECTED', note: 'Duplicada.' }),
		]);
		expect(global.fetch).toHaveBeenCalledWith(
			apiUrl + '/api/incidents/42/history',
			expect.objectContaining({ method: 'GET' }),
		);
	});

	test('rejects an incident history that is not an array', async () => {
		global.fetch.mockResolvedValueOnce({
			ok: true,
			status: 200,
			text: async () => JSON.stringify({ history: [] }),
		});
		const { getIncidentHistory } = require('./api');

		await expect(getIncidentHistory(42)).rejects.toMatchObject({ kind: 'unexpected' });
	});

	test('starts and resolves an assigned incident with a note', async () => {
		global.fetch
			.mockResolvedValueOnce({ ok: true, status: 200, text: async () => JSON.stringify({ id: 42, createdAt: '2026-11-12T10:00:00Z', status: 'IN_PROGRESS' }) })
			.mockResolvedValueOnce({ ok: true, status: 200, text: async () => JSON.stringify({ id: 42, createdAt: '2026-11-12T10:00:00Z', status: 'RESOLVED' }) });
		const { startIncident, resolveIncident } = require('./api');

		await expect(startIncident(42)).resolves.toMatchObject({ status: 'IN_PROGRESS' });
		await expect(resolveIncident(42, 'Bombilla sustituida.')).resolves.toMatchObject({ status: 'RESOLVED' });
		expect(global.fetch).toHaveBeenNthCalledWith(2, apiUrl + '/api/incidents/42/resolve', expect.objectContaining({
			method: 'POST',
			body: JSON.stringify({ note: 'Bombilla sustituida.' }),
		}));
	});

  test('sends the status and priority filters of the map only when they are set', async () => {
    global.fetch.mockResolvedValue({
      ok: true,
      status: 200,
      text: async () => '{"incidents":[],"truncated":true}',
    });
    const { getIncidentsWithinBounds } = require('./api');
    const bounds = { west: -4.8, south: 36.6, east: -4.4, north: 37.4 };
    const mapUrl = apiUrl + '/api/incidents/map?west=-4.8&south=36.6&east=-4.4&north=37.4';

    await expect(getIncidentsWithinBounds(bounds)).resolves.toEqual({ incidents: [], truncated: true });
    expect(global.fetch).toHaveBeenLastCalledWith(mapUrl, expect.any(Object));

    await getIncidentsWithinBounds(bounds, { status: 'IN_PROGRESS', priority: 'HIGH' });
    expect(global.fetch).toHaveBeenLastCalledWith(
      mapUrl + '&status=IN_PROGRESS&priority=HIGH',
      expect.any(Object),
    );
  });

  test('loads the dashboard indicators with and without filters', async () => {
    const indicators = { byStatus: [], resolvedInPeriod: 4, avgResolutionHours: 9.5, byCategory: [] };
    global.fetch.mockResolvedValue({
      ok: true,
      status: 200,
      text: async () => JSON.stringify(indicators),
    });
    const { getDashboardIndicators } = require('./api');

    await expect(getDashboardIndicators()).resolves.toEqual(indicators);
    expect(global.fetch).toHaveBeenLastCalledWith(apiUrl + '/api/dashboard/indicators', expect.any(Object));

    await getDashboardIndicators({ priority: 'HIGH', createdAfter: '2026-12-01T00:00:00.000Z' });
    expect(global.fetch).toHaveBeenLastCalledWith(
      apiUrl + '/api/dashboard/indicators?priority=HIGH&createdAfter=2026-12-01T00%3A00%3A00.000Z',
      expect.any(Object),
    );
  });

  test('rejects dashboard indicators without the expected figures', async () => {
    global.fetch.mockResolvedValueOnce({ ok: true, status: 200, text: async () => '{"byStatus":[]}' });
    const { getDashboardIndicators } = require('./api');

    await expect(getDashboardIndicators()).rejects.toMatchObject({ kind: 'unexpected' });
  });

  test('exposes the backend error body for a non-success response', async () => {
    global.fetch.mockResolvedValueOnce({
      ok: false,
      status: 400,
      text: async () => JSON.stringify({ message: 'El título es obligatorio.' }),
    });
    const { submitReport } = require('./api');

    await expect(
      submitReport({ id: '019b5c3e-7a10-7c42-8f1b-6d2e9f3a21bc', title: '', description: 'Descripción', latitude: 36.72, longitude: -4.42 }),
    ).rejects.toMatchObject({
      message: 'El título es obligatorio.',
      status: 400,
      payload: { message: 'El título es obligatorio.' },
    });
  });

  test('loads nearby incidents for the selected marker and keeps the response bounded', async () => {
    global.fetch.mockResolvedValueOnce({
      ok: true,
      status: 200,
      text: async () => JSON.stringify([{ id: 'incident-1', title: 'Bache', status: 'REPORTED', reportCount: 2, reportedByMe: false }]),
    });
    const { getNearbyIncidents } = require('./api');

    await expect(getNearbyIncidents({ latitude: 36.72, longitude: -4.42 })).resolves.toMatchObject([
      { id: 'incident-1', title: 'Bache', reportCount: 2 },
    ]);
    expect(global.fetch).toHaveBeenCalledWith(
      apiUrl + '/api/incidents/nearby?latitude=36.72&longitude=-4.42',
      expect.objectContaining({ method: 'GET' }),
    );
  });

  test('submits the client report id and optional incident id to the report endpoint', async () => {
    const report = { id: '019b5c3e-7a10-7c42-8f1b-6d2e9f3a21bc', incidentId: 'incident-1' };
    global.fetch.mockResolvedValueOnce({ ok: true, status: 201, text: async () => JSON.stringify(report) });
    const { submitReport } = require('./api');

    await expect(submitReport({ ...report, title: 'Bache', description: 'Hondo', latitude: 36.72, longitude: -4.42 }))
      .resolves.toEqual(report);
    expect(global.fetch).toHaveBeenCalledWith(
      apiUrl + '/api/reports',
      expect.objectContaining({ method: 'POST', body: JSON.stringify({
        id: report.id, title: 'Bache', description: 'Hondo', latitude: 36.72, longitude: -4.42, incidentId: report.incidentId,
      }) }),
    );
  });

  test('maps a network failure to the connection error', async () => {
    jest.useFakeTimers();
    jest.spyOn(Math, 'random').mockReturnValue(0.5);
    const warnSpy = jest.spyOn(console, 'warn').mockImplementation(() => {});
    global.fetch
      .mockRejectedValueOnce(new Error('socket closed'))
      .mockRejectedValueOnce(new Error('socket closed'))
      .mockRejectedValueOnce(new Error('socket closed'));
    const { getCategories } = require('./api');
    const request = getCategories();
    const rejection = expect(request).rejects.toMatchObject({
      message: 'No se pudo conectar con UrbanPulse. Comprueba tu conexión e inténtalo de nuevo.',
    });

    await jest.advanceTimersByTimeAsync(1000);
    await jest.advanceTimersByTimeAsync(3000);
    await rejection;
    expect(warnSpy).toHaveBeenCalledWith(expect.stringContaining('Error: socket closed'));
    warnSpy.mockRestore();
    Math.random.mockRestore();
  });

  test('retries transient GET failures with bounded backoff', async () => {
    jest.useFakeTimers();
    jest.spyOn(Math, 'random').mockReturnValue(0.5);
    global.fetch
      .mockRejectedValueOnce(new Error('offline'))
      .mockRejectedValueOnce(new Error('offline'))
      .mockResolvedValueOnce({ ok: true, status: 200, text: async () => '[]' });
    const { getCategories } = require('./api');
    const request = getCategories();

    await jest.advanceTimersByTimeAsync(1500);
    await jest.advanceTimersByTimeAsync(4500);
    await expect(request).resolves.toEqual([]);
    expect(global.fetch).toHaveBeenCalledTimes(3);
    Math.random.mockRestore();
  });

  test('does not retry writes after a transient failure', async () => {
    global.fetch.mockRejectedValueOnce(new Error('offline'));
    const { submitReport } = require('./api');

    await expect(
      submitReport({ id: '019b5c3e-7a10-7c42-8f1b-6d2e9f3a21bc', title: 'Farola', description: 'Fundida', latitude: 36.72, longitude: -4.42 }),
    ).rejects.toMatchObject({ kind: 'connection' });
    expect(global.fetch).toHaveBeenCalledTimes(1);
  });

  test('aborts a request that exceeds the timeout', async () => {
    jest.useFakeTimers();
    global.fetch.mockImplementation((_url, { signal }) =>
      new Promise((_resolve, reject) => {
        signal.addEventListener('abort', () => reject(new Error('aborted')));
      }),
    );
    const { getCategories } = require('./api');
    const request = getCategories();
    const rejection = expect(request).rejects.toMatchObject({
      message: 'No se pudo conectar con UrbanPulse. Comprueba tu conexión e inténtalo de nuevo.',
    });

    // The first timeout is retried once after 1 s; the 15 s budget prevents
    // starting a third attempt after the second timeout.
    await jest.advanceTimersByTimeAsync(22000);
    await rejection;
  });

  test('fails before making a request when the API URL is missing', async () => {
    delete process.env.EXPO_PUBLIC_API_URL;
    const { getCategories } = require('./api');

    await expect(getCategories()).rejects.toMatchObject({
      message: 'No se pudo conectar con UrbanPulse. Comprueba tu conexión e inténtalo de nuevo.',
    });
    expect(global.fetch).not.toHaveBeenCalled();
  });

  test('uploads an incident photo as multipart FormData with the photos field and decodes the returned list', async () => {
    const appendSpy = jest.spyOn(FormData.prototype, 'append');
    global.fetch.mockResolvedValueOnce({
      ok: true,
      status: 201,
      text: async () =>
        JSON.stringify([
          {
            id: 7,
            url: '/api/incidents/42/photos/7',
            contentType: 'image/jpeg',
            sizeBytes: 12345,
            createdAt: '2026-11-10T10:00:00Z',
          },
        ]),
    });
    const { setAccessToken, uploadReportPhoto } = require('./api');
    setAccessToken('jwt-token');

    try {
      const result = await uploadReportPhoto(42, {
        uri: 'file:///tmp/photo.jpg',
        mimeType: 'image/jpeg',
        fileName: 'photo.jpg',
      });

      expect(result).toMatchObject({
        id: 7,
        url: '/api/incidents/42/photos/7',
        contentType: 'image/jpeg',
      });
      const [fieldName, file] = appendSpy.mock.calls[0];
      expect(fieldName).toBe('photos');
      expect(file).toMatchObject({
        uri: 'file:///tmp/photo.jpg',
        name: 'photo.jpg',
        type: 'image/jpeg',
      });
      expect(file.bytes).toEqual(expect.any(Function));
      expect(global.fetch).toHaveBeenCalledWith(
        apiUrl + '/api/reports/42/photos',
        expect.objectContaining({
          method: 'POST',
          headers: {
            Accept: 'application/json',
            Authorization: 'Bearer jwt-token',
          },
          body: expect.any(FormData),
        }),
      );
    } finally {
      appendSpy.mockRestore();
    }
  });

  test('allows a photo upload 60 seconds before timing out and logs the timeout distinctly', async () => {
    jest.useFakeTimers();
    const warnSpy = jest.spyOn(console, 'warn').mockImplementation(() => {});
    global.fetch.mockImplementation((_url, { signal }) =>
      new Promise((_resolve, reject) => {
        signal.addEventListener('abort', () => reject(new Error('aborted')));
      }),
    );
    const { uploadReportPhoto } = require('./api');
    let settled = false;
    const request = uploadReportPhoto(42, {
      uri: 'file:///tmp/photo.jpg',
      mimeType: 'image/jpeg',
      fileName: 'photo.jpg',
    });
    request.then(() => { settled = true; }, () => { settled = true; });
    const rejection = expect(request).rejects.toMatchObject({
      kind: 'connection',
      message: 'No se pudo conectar con UrbanPulse. Comprueba tu conexión e inténtalo de nuevo.',
    });

    try {
      await jest.advanceTimersByTimeAsync(10000);
      expect(settled).toBe(false);
      expect(global.fetch).toHaveBeenCalledTimes(1);

      await jest.advanceTimersByTimeAsync(50000);
      await rejection;
      expect(settled).toBe(true);
      expect(warnSpy).toHaveBeenCalledWith(expect.stringContaining('timeout'));
    } finally {
      warnSpy.mockRestore();
    }
  });

  test.each([
    [
      '{"message":"El servicio de fotografías no está disponible. Inténtalo de nuevo en unos minutos.","errors":{}}',
      'El servicio de fotografías no está disponible. Inténtalo de nuevo en unos minutos.',
    ],
    ['<html>503 Service Unavailable</html>', 'Algo ha fallado en UrbanPulse. Inténtalo de nuevo en unos minutos.'],
  ])('explains why a photo cannot be uploaded when the service is unavailable', async (body, message) => {
    const warnSpy = jest.spyOn(console, 'warn').mockImplementation(() => {});
    global.fetch.mockResolvedValueOnce({ ok: false, status: 503, text: async () => body });
    const { uploadReportPhoto } = require('./api');

    try {
      await expect(uploadReportPhoto(42, { uri: 'file:///tmp/photo.jpg' }))
        .rejects.toMatchObject({ kind: 'server', status: 503, message });
      expect(global.fetch).toHaveBeenCalledTimes(1);
    } finally {
      warnSpy.mockRestore();
    }
  });

  test('surfaces the backend validation message when a photo is rejected for type or size', async () => {
    global.fetch.mockResolvedValueOnce({
      ok: false,
      status: 400,
      text: async () =>
        JSON.stringify({
          message: 'El archivo supera el tamaño máximo de 5 MB.',
        }),
    });
    const { uploadReportPhoto } = require('./api');

    await expect(
      uploadReportPhoto(42, {
        uri: 'file:///tmp/huge.jpg',
        mimeType: 'image/jpeg',
        fileName: 'huge.jpg',
      }),
    ).rejects.toMatchObject({
      message: 'El archivo supera el tamaño máximo de 5 MB.',
      status: 400,
    });
  });

  test('explains an HTTP 413 photo upload response instead of showing a generic validation error', async () => {
    global.fetch.mockResolvedValueOnce({
      ok: false,
      status: 413,
      text: async () => '',
    });
    const { uploadReportPhoto } = require('./api');

    await expect(
      uploadReportPhoto(42, {
        uri: 'file:///too-large.jpg',
        mimeType: 'image/jpeg',
        fileName: 'too-large.jpg',
      }),
    ).rejects.toMatchObject({
      kind: 'invalid',
      status: 413,
      message: 'La foto supera el límite de 5 MB. Selecciona otra imagen o reduce su tamaño.',
    });
  });

  test('builds an authenticated image source for incident detail photos', () => {
    const { getIncidentPhotoSource, setAccessToken } = require('./api');
    setAccessToken('jwt-token');

    expect(getIncidentPhotoSource('/api/incidents/42/photos/7')).toEqual({
      uri: apiUrl + '/api/incidents/42/photos/7',
      headers: { Authorization: 'Bearer jwt-token' },
    });
  });

  test('does not send the session token to a photo URL on another host', () => {
    const { getIncidentPhotoSource, setAccessToken } = require('./api');
    setAccessToken('jwt-token');

    expect(getIncidentPhotoSource('https://another-host.example/photo.jpg')).toBeNull();
  });

  test('downloads an incident photo from the storage without sending it the session token', async () => {
    const signedUrl = 'https://storage.example/download?signature=abc';
    global.fetch.mockResolvedValueOnce({
      ok: false,
      status: 302,
      headers: { get: (name) => (name === 'location' ? signedUrl : null) },
    }).mockResolvedValueOnce({
      ok: true,
      status: 200,
      headers: { get: () => 'image/jpeg' },
      arrayBuffer: async () => new Uint8Array([0xff, 0xd8, 0xff]).buffer,
    });
    const { downloadIncidentPhoto, setAccessToken } = require('./api');
    setAccessToken('jwt-token');

    const file = await downloadIncidentPhoto('/api/incidents/42/photos/7');

    expect(global.fetch).toHaveBeenNthCalledWith(
      1,
      apiUrl + '/api/incidents/42/photos/7',
      expect.objectContaining({
        method: 'GET',
        redirect: 'manual',
        headers: {
          Accept: 'image/jpeg, image/png, image/webp',
          Authorization: 'Bearer jwt-token',
        },
      }),
    );
    expect(global.fetch).toHaveBeenNthCalledWith(
      2,
      signedUrl,
      expect.objectContaining({ headers: { Accept: 'image/jpeg, image/png, image/webp' } }),
    );
    expect(file.uri).toMatch(/^file:\/\/\/cache\/urbanpulse-incident-photo-.*\.jpg$/);
    expect(file.content).toBeInstanceOf(ArrayBuffer);
  });

  test('keeps the session when the photo storage rejects the signed URL', async () => {
    global.fetch.mockResolvedValueOnce({
      ok: false,
      status: 302,
      headers: { get: () => 'https://storage.example/download?signature=expired' },
    }).mockResolvedValueOnce({ ok: false, status: 401, headers: { get: () => null } });
    const { downloadIncidentPhoto, setUnauthorizedHandler } = require('./api');
    const onUnauthorized = jest.fn();
    setUnauthorizedHandler(onUnauthorized);
    const warn = jest.spyOn(console, 'warn').mockImplementation(() => {});

    await expect(downloadIncidentPhoto('/api/incidents/42/photos/7')).rejects.toMatchObject({
      kind: 'server',
      status: 401,
    });
    expect(onUnauthorized).not.toHaveBeenCalled();
    expect(warn.mock.calls.flat().join(' ')).not.toContain('signature');
    warn.mockRestore();
  });

  test('reports an incident photo authorization failure', async () => {
    global.fetch.mockResolvedValueOnce({
      ok: false,
      status: 403,
      headers: { get: () => 'application/json' },
    });
    const { downloadIncidentPhoto } = require('./api');

    await expect(downloadIncidentPhoto('/api/incidents/42/photos/7')).rejects.toMatchObject({
      kind: 'forbidden',
      status: 403,
      message: 'No tienes permiso para hacer esto.',
    });
  });

});
