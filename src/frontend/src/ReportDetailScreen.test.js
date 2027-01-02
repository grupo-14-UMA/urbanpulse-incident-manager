/* global afterEach, beforeEach, describe, expect, jest, test */
import { act } from 'react';
import { createRoot } from 'test-renderer';

import ReportDetailScreen from '../app/reports/[id]';
import { getIncident, getIncidentHistory, getReport, uploadReportPhoto } from './api';
import { pickPhotoFromGallery } from './incidentPhotos';

jest.mock('expo-router', () => ({ useLocalSearchParams: () => ({ id: 'report' }) }));
jest.mock('react-native', () => ({
  ActivityIndicator: () => null,
  Image: () => null,
  Platform: { OS: 'ios' },
  Pressable: ({ onPress, disabled, children }) => <button onClick={onPress} disabled={disabled}>{children}</button>,
  ScrollView: ({ children }) => <div>{children}</div>,
  StyleSheet: { create: (styles) => styles },
  Text: ({ children }) => <span>{children}</span>,
  TextInput: (props) => <input {...props} />,
  View: ({ children }) => <div>{children}</div>,
}));
jest.mock('react-native-safe-area-context', () => ({ useSafeAreaInsets: () => ({ bottom: 0 }) }));
jest.mock('./AuthContext', () => ({
  useAuth: () => ({ status: 'signedIn', session: { user: { id: 1, role: 'CITIZEN' } } }),
}));
jest.mock('./StatusHistory', () => ({ StatusHistory: () => null }));
jest.mock('./IncidentPhotoImage', () => ({ IncidentPhotoImage: ({ photo }) => <p>{photo.url}</p> }));
jest.mock('expo-image-picker', () => ({}));
jest.mock('expo-image-manipulator', () => ({}));
jest.mock('expo-file-system', () => ({}));
jest.mock('./incidentPhotos', () => ({
  ...jest.requireActual('./incidentPhotos'),
  pickPhotoFromGallery: jest.fn(),
}));
jest.mock('./api', () => ({
  canRetryRead: (error) => error?.kind === 'connection',
  getIncident: jest.fn(),
  getIncidentHistory: jest.fn(),
  getReport: jest.fn(),
  uploadReportPhoto: jest.fn(),
}));

const NO_PHOTOS = 'El técnico todavía no ha añadido fotos.';
const photo = (id) => ({ id, url: `/photos/${id}` });
const report = (...photos) => ({
  id: 'report', incidentId: 'incident', title: 'Farola', description: 'Mi texto', createdAt: '2027-01-02T10:00:00Z',
  incidentStatus: 'REPORTED', photos,
});
const lost = Object.assign(new Error('No hay conexión.'), { kind: 'connection' });

describe('Mi reporte', () => {
  let root;

  beforeEach(() => {
    [getIncident, getIncidentHistory, getReport, uploadReportPhoto, pickPhotoFromGallery]
      .forEach((mock) => mock.mockReset());
    getReport.mockResolvedValue(report());
    getIncident.mockResolvedValue({ status: 'RESOLVED', photos: [] });
    getIncidentHistory.mockResolvedValue([]);
    root = createRoot();
  });

  afterEach(async () => {
    await act(async () => root.unmount());
  });

  const render = () => act(async () => root.render(<ReportDetailScreen />));

  function press(label) {
    const [button] = root.container.queryAll((node) => node.type === 'button' && textOf(node) === label);
    expect(button).toBeDefined();
    expect(button.props.disabled).toBeFalsy();
    return act(async () => { button.props.onClick(); });
  }

  function textOf(node) {
    return typeof node === 'string' ? node : node.children.map(textOf).join('');
  }

  const screenText = () => textOf(root.container);

  test('shows the own photos and only those of the technician', async () => {
    getReport.mockResolvedValue(report(photo('own')));
    getIncident.mockResolvedValue({
      status: 'RESOLVED', photos: [{ ...photo('technician'), fromTechnician: true }, photo('another-citizen')],
    });
    await render();
    expect(screenText()).toContain('/photos/own');
    expect(screenText()).toContain('/photos/technician');
    expect(screenText()).not.toContain('another-citizen');
    expect(screenText()).not.toContain(NO_PHOTOS);
  });

  test('a failed load can be retried', async () => {
    getReport.mockRejectedValueOnce(lost);
    await render();
    expect(screenText()).toContain('No hay conexión.');
    await press('Reintentar');
    expect(screenText()).toContain('Mi texto');
  });

  test('a report that does not exist offers no retry', async () => {
    getReport.mockRejectedValue(Object.assign(new Error('No existe'), { status: 404, kind: 'notFound' }));
    await render();
    expect(screenText()).toBe('Este reporte no existe.');
  });

  test('the notice of the third photo stays visible, without loading the incident again', async () => {
    getReport.mockResolvedValueOnce(report(photo('a'), photo('b')))
      .mockResolvedValueOnce(report(photo('a'), photo('b'), photo('c')));
    pickPhotoFromGallery.mockResolvedValue({ status: 'picked', photo: { uri: 'file:///c.jpg' } });
    await render();
    await press('Elegir de galería');
    await press('Subir foto');

    expect(screenText()).toContain('/photos/c');
    expect(screenText()).toContain('La foto se ha añadido a tu reporte.');
    expect(getIncident).toHaveBeenCalledTimes(1);
    expect(getIncidentHistory).toHaveBeenCalledTimes(1);
  });

  test('says that the technician has no photos only when the incident has loaded', async () => {
    let fail;
    getIncident.mockImplementationOnce(() => new Promise((_, reject) => { fail = reject; }));
    await render();
    expect(screenText()).not.toContain(NO_PHOTOS);
    await act(async () => fail(lost));
    expect(screenText()).toContain('No se pudieron cargar las fotos del técnico.');
    expect(screenText()).not.toContain(NO_PHOTOS);
    await press('Reintentar');
    expect(screenText()).toContain(NO_PHOTOS);
  });
});
