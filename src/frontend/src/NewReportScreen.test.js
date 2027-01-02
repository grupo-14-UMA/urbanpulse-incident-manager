/* global afterEach, beforeEach, describe, expect, jest, test */
import { act } from 'react';
import { createRoot } from 'test-renderer';

import NewIncidentScreen from '../app/incidents/new';
import { getNearbyIncidents, submitReport, uploadReportPhoto } from './api';
import { pickPhotoFromGallery } from './incidentPhotos';

const mockBack = jest.fn();
const mockPush = jest.fn();

jest.mock('expo-router', () => ({
  useNavigation: () => ({ addListener: () => () => {} }),
  useRouter: () => ({ back: mockBack, push: mockPush }),
}));
jest.mock('expo-location', () => ({
  Accuracy: { Balanced: 3 },
  requestForegroundPermissionsAsync: async () => ({ status: 'granted' }),
  getCurrentPositionAsync: async () => ({ coords: { latitude: 36.72, longitude: -4.42 } }),
}));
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
jest.mock('react-native-maps', () => ({
  __esModule: true,
  default: ({ onPress, children }) => <section onClick={onPress}>{children}</section>,
  Marker: () => null,
}));
jest.mock('./map', () => ({ OsmAttribution: () => null, OsmTiles: () => null }));
jest.mock('./AuthContext', () => ({
  useAuth: () => ({ status: 'signedIn', session: { user: { id: 1, role: 'CITIZEN' } } }),
}));
jest.mock('expo-image-picker', () => ({}));
jest.mock('expo-image-manipulator', () => ({}));
jest.mock('expo-file-system', () => ({}));
jest.mock('./incidentPhotos', () => ({
  ...jest.requireActual('./incidentPhotos'),
  pickPhotoFromGallery: jest.fn(),
}));
jest.mock('./api', () => ({
  getCategories: jest.fn(async () => []),
  getNearbyIncidents: jest.fn(),
  submitReport: jest.fn(),
  uploadReportPhoto: jest.fn(),
}));

const SAME = 'Es el mismo problema';
const AS_NEW = 'Continuar con un reporte nuevo';
const lamp = { id: 'lamp', title: 'Farola rota', status: 'REPORTED', reportCount: 2, reportedByMe: false };
const bench = { id: 'bench', title: 'Banco roto', status: 'VALIDATED', reportCount: 1, reportedByMe: false };
const stored = { id: 'report', incidentId: 'incident' };
const lost = Object.assign(new Error('No hay conexión.'), { kind: 'connection' });
const failure = (status, message) => Object.assign(new Error(message), { status });

describe('Nueva incidencia', () => {
  let root;

  beforeEach(async () => {
    [mockBack, mockPush, getNearbyIncidents, submitReport, uploadReportPhoto, pickPhotoFromGallery]
      .forEach((mock) => mock.mockReset());
    submitReport.mockResolvedValue(stored);
    root = createRoot();
    await act(async () => root.render(<NewIncidentScreen />));
    await write('Ej.: Farola fundida', 'Farola');
    await write('Describe el problema', 'No se enciende');
  });

  afterEach(async () => {
    await act(async () => root.unmount());
  });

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

  const field = (placeholder) => root.container.queryAll((node) => node.props.placeholder === placeholder)[0];
  const write = (placeholder, text) => act(async () => { field(placeholder).props.onChangeText(text); });
  const sent = () => submitReport.mock.calls.map(([report]) => report);
  const moveMarker = () => act(async () => {
    const [map] = root.container.queryAll((node) => node.type === 'section');
    map.props.onClick({ nativeEvent: { coordinate: { latitude: 36.8, longitude: -4.5 } } });
  });

  test('sends the report without an extra step when nothing is nearby', async () => {
    getNearbyIncidents.mockResolvedValue([]);
    await press('Enviar reporte');

    expect(sent()).toHaveLength(1);
    expect(sent()[0]).toMatchObject({ title: 'Farola', description: 'No se enciende', latitude: 36.72 });
    expect(sent()[0].incidentId).toBeUndefined();
    expect(mockBack).toHaveBeenCalledTimes(1);
  });

  test('a failed nearby search does not block the report', async () => {
    getNearbyIncidents.mockRejectedValue(lost);
    await press('Enviar reporte');
    expect(sent()).toHaveLength(1);
    expect(mockBack).toHaveBeenCalledTimes(1);
  });

  test('joins the chosen incident with its own text', async () => {
    getNearbyIncidents.mockResolvedValue([lamp]);
    await press('Enviar reporte');
    expect(sent()).toHaveLength(0);
    await press(SAME);

    expect(sent()).toEqual([expect.objectContaining({ incidentId: 'lamp', description: 'No se enciende' })]);
    expect(mockBack).toHaveBeenCalledTimes(1);
  });

  test('goes on with a new report when none of the nearby ones is the same', async () => {
    getNearbyIncidents.mockResolvedValue([lamp]);
    await press('Enviar reporte');
    await press(AS_NEW);
    expect(sent()).toHaveLength(1);
    expect(sent()[0].incidentId).toBeUndefined();
  });

  test('moving the marker repeats the search', async () => {
    getNearbyIncidents.mockResolvedValueOnce([lamp]).mockResolvedValueOnce([bench]);
    await press('Enviar reporte');
    await moveMarker();
    expect(screenText()).not.toContain('Farola rota');
    await press('Enviar reporte');
    expect(getNearbyIncidents).toHaveBeenLastCalledWith({ latitude: 36.8, longitude: -4.5 });
    expect(screenText()).toContain('Banco roto');
    expect(sent()).toHaveLength(0);
  });

  // The join may be stored even if its answer was lost. Sending the same id as a new report
  // would return that join, and the citizen would believe that they had created another one.
  test.each([['no answer', lost], ['a 500', failure(500, 'Algo ha fallado.')]])(
    'after a join with %s only the same join can be retried', async (_, error) => {
      getNearbyIncidents.mockResolvedValue([lamp, bench]);
      submitReport.mockRejectedValueOnce(error);
      await press('Enviar reporte');
      await act(async () => root.container.queryAll((node) => node.type === 'button' && textOf(node) === SAME)[0].props.onClick());

      expect(screenText()).toContain(error.message);
      expect(screenText()).not.toContain(SAME);
      expect(screenText()).not.toContain(AS_NEW);
      expect(field('Ej.: Farola fundida').props.editable).toBe(false);

      await press('Reintentar');
      expect(sent()[1]).toEqual(sent()[0]);
      expect(sent()[1].incidentId).toBe('lamp');
      expect(mockBack).toHaveBeenCalledTimes(1);
    });

  test('retrying a new report after losing the answer keeps its id', async () => {
    getNearbyIncidents.mockResolvedValue([]);
    submitReport.mockRejectedValueOnce(lost);
    await press('Enviar reporte');
    await press('Enviar reporte');
    expect(sent()).toHaveLength(2);
    expect(sent()[1]).toEqual(sent()[0]);
    expect(getNearbyIncidents).toHaveBeenCalledTimes(1);
  });

  test('a closed incident is explained and the new report keeps the text and the photos', async () => {
    const photo = { uri: 'file:///foto.jpg', uploaded: false };
    pickPhotoFromGallery.mockResolvedValue({ status: 'picked', photo });
    getNearbyIncidents.mockResolvedValueOnce([lamp]).mockResolvedValueOnce([]);
    submitReport.mockRejectedValueOnce(failure(409, 'La incidencia ya no está abierta.'));
    await press('Elegir de galería');
    await press('Enviar reporte');
    await press(SAME);
    expect(screenText()).toContain('se ha cerrado mientras escribías');

    await press('Registrar un nuevo reporte');
    expect(sent()[1]).toMatchObject({ title: 'Farola', description: 'No se enciende' });
    expect(sent()[1].incidentId).toBeUndefined();
    expect(uploadReportPhoto).toHaveBeenCalledWith('report', expect.objectContaining({ uri: photo.uri }));
  });

  test('a 409 for an incident already reported is not explained as closed', async () => {
    getNearbyIncidents.mockResolvedValueOnce([lamp])
      .mockResolvedValueOnce([{ ...lamp, reportedByMe: true, ownReportId: 'mine' }]);
    submitReport.mockRejectedValueOnce(failure(409, 'Ya has enviado un reporte de esta incidencia.'));
    await press('Enviar reporte');
    await press(SAME);

    expect(screenText()).toContain('Ya has avisado de esto');
    expect(screenText()).not.toContain('se ha cerrado');
    expect(screenText()).not.toContain('Registrar un nuevo reporte');
    await press('Ya has avisado de esto · Ver incidencia');
    expect(mockPush).toHaveBeenCalledWith('/reports/mine');
  });

  test('moving the marker removes the message about the previous list', async () => {
    getNearbyIncidents.mockResolvedValueOnce([lamp])
      .mockResolvedValueOnce([{ ...lamp, reportedByMe: true, ownReportId: 'mine' }]);
    submitReport.mockRejectedValueOnce(failure(409, 'Ya has enviado un reporte de esta incidencia.'));
    await press('Enviar reporte');
    await press(SAME);
    expect(screenText()).toContain('Puedes abrir tu reporte desde la lista');

    await moveMarker();
    expect(screenText()).not.toContain('Farola rota');
    expect(screenText()).not.toContain('Puedes abrir tu reporte desde la lista');
  });

  test('a 404 when joining is explained and the report can go on as a new one', async () => {
    getNearbyIncidents.mockResolvedValue([lamp]);
    submitReport.mockRejectedValueOnce(failure(404, 'La incidencia no existe.'));
    await press('Enviar reporte');
    await press(SAME);

    expect(screenText()).toContain('La incidencia no existe.');
    expect(screenText()).not.toContain('se ha cerrado');
    expect(field('Ej.: Farola fundida').props.editable).toBe(true);
    await press(AS_NEW);
    expect(sent()).toHaveLength(2);
    expect(sent()[1].incidentId).toBeUndefined();
    expect(mockBack).toHaveBeenCalledTimes(1);
  });

  test('a 400 lets the citizen correct the form', async () => {
    getNearbyIncidents.mockResolvedValue([]);
    submitReport.mockRejectedValueOnce(failure(400, 'Revisa los datos.'));
    await press('Enviar reporte');
    expect(screenText()).toContain('Revisa los datos.');
    expect(field('Ej.: Farola fundida').props.editable).toBe(true);
    await write('Ej.: Farola fundida', 'Otra');
    await press('Enviar reporte');
    expect(sent()[1].title).toBe('Otra');
  });

  test('the title cannot exceed what the backend accepts', () => {
    expect(field('Ej.: Farola fundida').props.maxLength).toBe(255);
  });
});
