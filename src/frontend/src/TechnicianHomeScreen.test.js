/* global afterEach, beforeEach, describe, expect, jest, test */
import { act } from 'react';
import { Platform } from 'react-native';
import { createRoot } from 'test-renderer';

import HomeScreen from '../app/index';
import { getAssignedIncidents } from './api';

const mockRouter = { push: jest.fn() };
const mockSignOut = jest.fn();

jest.mock('expo-router', () => ({
  useFocusEffect: (callback) => {
    const { useEffect } = require('react');
    useEffect(() => callback(), [callback]);
  },
  useRouter: () => mockRouter,
}));

jest.mock('expo-router/react-navigation', () => ({ useHeaderHeight: () => 100 }));
jest.mock('react-native', () => ({
  Platform: { OS: 'ios' },
  ActivityIndicator: () => null,
  Pressable: ({ onPress, children }) => <button onClick={onPress}>{children}</button>,
  ScrollView: ({ children }) => <div>{children}</div>,
  StyleSheet: { absoluteFill: {}, create: (styles) => styles },
  Text: ({ children }) => <span>{children}</span>,
  View: ({ children, style }) => <div style={style}>{children}</div>,
}));
jest.mock('react-native-maps', () => ({ __esModule: true, default: () => null, Marker: () => null }));
jest.mock('react-native-safe-area-context', () => ({ useSafeAreaInsets: () => ({ top: 0, bottom: 0 }) }));
jest.mock('./AuthContext', () => ({
  useAuth: () => ({ status: 'signedIn', session: { user: { role: 'TECHNICIAN' } }, signOut: mockSignOut }),
}));
jest.mock('./AuthenticationScreen', () => ({ AuthenticationScreen: () => null }));
jest.mock('./IncidentCard', () => ({ IncidentCard: () => null }));
jest.mock('./map', () => ({ MALAGA_REGION: {}, OSM_MAP_PROPS: {}, OsmAttribution: () => null, OsmTiles: () => null }));
jest.mock('./api', () => ({ getAssignedIncidents: jest.fn(), getIncidentsWithinBounds: jest.fn() }));

describe('Inicio del técnico', () => {
  let root;

  beforeEach(() => {
    getAssignedIncidents.mockReset();
    getAssignedIncidents.mockResolvedValue({ incidents: [], page: 0, hasMore: false });
    mockRouter.push.mockReset();
    mockSignOut.mockReset();
    root = createRoot();
  });

  afterEach(async () => {
    await act(async () => root.unmount());
  });

  test('shows the empty work message, then summary and sign out controls', async () => {
    await act(async () => root.render(<HomeScreen />));
    const text = root.container.queryAll((node) => typeof node.props.children === 'string')
      .map((node) => node.props.children);
    expect(text).toContain('Mis trabajos');
    expect(text).toContain('Todavía no tienes trabajos pendientes asignados.');
    expect(text).toContain('Mi resumen');
    expect(text).toContain('Cerrar sesión');
    expect(text.indexOf('Mi resumen')).toBeLessThan(text.indexOf('Cerrar sesión'));
    expect(text.filter((label) => label === 'Cerrar sesión')).toHaveLength(1);

    const summaryButton = root.container.queryAll((node) => node.type === 'button' &&
      node.queryAll((child) => child.props.children === 'Mi resumen').length > 0)[0];
    await act(async () => summaryButton.props.onClick());
    expect(mockRouter.push).toHaveBeenCalledWith('/technician-summary');
  });

  test.each([['ios', 124], ['android', 24]])('starts below the header on %s', async (os, paddingTop) => {
    Platform.OS = os;
    await act(async () => root.render(<HomeScreen />));
    const screen = root.container.queryAll((node) => node.type === 'div')[0];
    expect(Object.assign({}, ...screen.props.style).paddingTop).toBe(paddingTop);
  });
});
