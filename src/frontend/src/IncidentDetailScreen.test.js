/* global afterEach, beforeEach, describe, expect, jest, test */
import { act } from 'react';
import { createRoot } from 'test-renderer';

import IncidentDetailScreen from '../app/incidents/[id]';

let mockRole;

jest.mock('expo-router', () => ({ useLocalSearchParams: () => ({ id: 'incident' }) }));
jest.mock('expo-image', () => ({ Image: () => null }));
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
jest.mock('react-native-maps', () => ({ __esModule: true, default: () => null, Marker: () => null }));
jest.mock('./map', () => ({ OsmAttribution: () => null, OsmTiles: () => null }));
jest.mock('./AuthContext', () => ({
  useAuth: () => ({ status: 'signedIn', session: { user: { id: 1, role: mockRole } } }),
}));
jest.mock('./StatusHistory', () => ({ StatusHistory: () => null }));
jest.mock('./IncidentPhotoImage', () => ({ IncidentPhotoImage: () => null }));
jest.mock('./incidentPhotos', () => ({ MAX_INCIDENT_PHOTOS: 3, photosOfRole: () => [] }));
jest.mock('./api', () => ({
  getIncident: async () => ({
    title: 'Farola', description: 'No se enciende', status: 'REPORTED', createdAt: '2027-01-02T10:00:00Z',
    latitude: 36.72, longitude: -4.42, photos: [],
  }),
  getIncidentHistory: async () => [],
}));

describe('Incidencia', () => {
  let root;

  beforeEach(() => {
    root = createRoot();
  });

  afterEach(async () => {
    await act(async () => root.unmount());
  });

  async function labels(role) {
    mockRole = role;
    await act(async () => root.render(<IncidentDetailScreen />));
    return root.container.queryAll((node) => node.type === 'span').map((node) => node.children.join(''));
  }

  test('tells a citizen which text is theirs and which date is of the incident', async () => {
    const shown = await labels('CITIZEN');
    expect(shown).toEqual(expect.arrayContaining(['Mi descripción', 'Fecha de registro de la incidencia']));
    expect(shown).not.toContain('Descripción');
  });

  test('a technician reads the description of the incident', async () => {
    const shown = await labels('TECHNICIAN');
    expect(shown).toEqual(expect.arrayContaining(['Descripción', 'Fecha de registro']));
    expect(shown).not.toContain('Mi descripción');
  });
});
