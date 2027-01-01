/* global afterEach, beforeEach, describe, expect, jest, test */
import { act } from 'react';
import { createRoot } from 'test-renderer';

import TechnicianSummaryScreen from '../app/technician-summary';
import { getDashboardIndicators, getIncidentsWithinBounds } from './api';

let mockRole = 'TECHNICIAN';

jest.mock('expo-router', () => ({
  Redirect: () => null,
  useFocusEffect: (callback) => {
    const { useEffect } = require('react');
    useEffect(() => callback(), [callback]);
  },
  useRouter: () => ({ push: jest.fn() }),
}));

jest.mock('react-native', () => ({
  ActivityIndicator: () => null,
  Pressable: ({ onPress, children }) => <button onClick={onPress}>{children}</button>,
  ScrollView: ({ children }) => <div>{children}</div>,
  StyleSheet: { absoluteFill: {}, create: (styles) => styles },
  Text: ({ children }) => <span>{children}</span>,
  View: ({ children }) => <div>{children}</div>,
}));

jest.mock('react-native-maps', () => {
  const { forwardRef, useImperativeHandle } = require('react');
  const MapView = forwardRef(({ children, onMapReady }, ref) => {
    useImperativeHandle(ref, () => ({
      getMapBoundaries: async () => ({
        northEast: { latitude: 37.4, longitude: -4.4 },
        southWest: { latitude: 36.6, longitude: -4.8 },
      }),
    }));
    const { useEffect } = require('react');
    useEffect(() => onMapReady(), [onMapReady]);
    return <div>{children}</div>;
  });
  MapView.displayName = 'MapView';
  return { __esModule: true, default: MapView, Marker: () => null };
});

jest.mock('react-native-safe-area-context', () => ({ useSafeAreaInsets: () => ({ top: 0, bottom: 0 }) }));
jest.mock('../src/AuthContext', () => ({
  useAuth: () => ({ status: 'signedIn', session: { user: { role: mockRole } }, signOut: jest.fn() }),
}));
jest.mock('../src/IncidentCard', () => ({ IncidentCard: ({ incident }) => <div>{incident.title}</div> }));
jest.mock('./map', () => ({
  MALAGA_REGION: {}, OSM_MAP_PROPS: {}, OsmAttribution: () => null, OsmTiles: () => null,
}));
jest.mock('./api', () => ({
  getDashboardIndicators: jest.fn(),
  getIncidentsWithinBounds: jest.fn(),
}));

const baseFigures = {
  byStatus: [
    { status: 'ASSIGNED', count: 2 },
    { status: 'IN_PROGRESS', count: 3 },
  ],
  resolvedInPeriod: 4,
  avgResolutionHours: 9.5,
  byCategory: [],
};

describe('Mi resumen del técnico', () => {
  let root;

  beforeEach(() => {
    mockRole = 'TECHNICIAN';
    getDashboardIndicators.mockReset();
    getIncidentsWithinBounds.mockReset();
    getDashboardIndicators.mockResolvedValue(baseFigures);
    getIncidentsWithinBounds.mockResolvedValue({ incidents: [], truncated: false });
    root = createRoot();
  });

  afterEach(async () => {
    await act(async () => root.unmount());
  });

  async function render() {
    await act(async () => root.render(<TechnicianSummaryScreen />));
  }

  function visibleText() {
    return root.container.queryAll((node) => ['string', 'number'].includes(typeof node.props.children))
      .map((node) => node.props.children);
  }

  function press(label) {
    const button = root.container.queryAll((node) => node.type === 'button' &&
      node.queryAll((child) => child.props.children === label).length > 0)[0];
    expect(button).toBeDefined();
    return act(async () => button.props.onClick());
  }

  test('shows the technician figures with indicator data', async () => {
    await render();
    expect(visibleText()).toContain('Mi resumen');
    expect(visibleText()).not.toContain('Cerrar sesión');
    expect(visibleText()).toContain('Asignadas');
    expect(visibleText()).toContain(2);
    expect(visibleText()).toContain(3);
    expect(visibleText()).toContain(4);
    expect(visibleText()).toContain('9,5 h');
    expect(getDashboardIndicators).toHaveBeenCalledTimes(2);
    expect(getIncidentsWithinBounds).toHaveBeenCalledWith(expect.any(Object), expect.objectContaining({
      status: undefined,
      priority: undefined,
    }));
  });

  test('shows zero figures and an empty map message when the technician has no work', async () => {
    getDashboardIndicators.mockResolvedValue({
      byStatus: [], resolvedInPeriod: 0, avgResolutionHours: null, byCategory: [],
    });
    await render();
    expect(visibleText()).toContain('Todavía no tienes trabajos abiertos asignados.');
    expect(visibleText()).toContain(0);
    expect(visibleText()).toContain('—');
    expect(getIncidentsWithinBounds).toHaveBeenCalled();
  });

  test('shows an empty message when the visible map area has no matching work', async () => {
    await render();
    expect(visibleText()).toContain('No hay trabajos en esta zona con esos filtros.');
  });

  test('applies status only to the map and priority to figures and map', async () => {
    await render();
    await press('En curso');
    expect(getIncidentsWithinBounds).toHaveBeenLastCalledWith(expect.any(Object), expect.objectContaining({
      status: 'IN_PROGRESS', priority: undefined,
    }));
    expect(getDashboardIndicators).toHaveBeenCalledTimes(2);

    await press('Alta');
    expect(getIncidentsWithinBounds).toHaveBeenLastCalledWith(expect.any(Object), expect.objectContaining({
      status: 'IN_PROGRESS', priority: 'HIGH',
    }));
    expect(getDashboardIndicators).toHaveBeenCalledTimes(4);
    expect(getDashboardIndicators).toHaveBeenLastCalledWith(expect.objectContaining({ priority: 'HIGH' }));
  });

  test('shows an error and retries the figures', async () => {
    getDashboardIndicators.mockRejectedValueOnce(new Error('No hay conexión.'));
    await render();
    expect(visibleText()).toContain('No hay conexión.');
    await press('Reintentar');
    expect(getDashboardIndicators).toHaveBeenCalledTimes(4);
    expect(visibleText()).toContain('Mi resumen');
  });

  test('shows a map error and lets the technician retry', async () => {
    getIncidentsWithinBounds.mockRejectedValueOnce(new Error('No se pudo cargar el mapa.'));
    await render();
    expect(visibleText()).toContain('No se pudo cargar el mapa.');
    await press('Reintentar');
    expect(getIncidentsWithinBounds).toHaveBeenCalledTimes(2);
    expect(visibleText()).not.toContain('No se pudo cargar el mapa.');
  });

  test('does not show the summary or request technician data to a citizen', async () => {
    mockRole = 'CITIZEN';
    await render();
    expect(visibleText()).not.toContain('Mi resumen');
    expect(getDashboardIndicators).not.toHaveBeenCalled();
    expect(getIncidentsWithinBounds).not.toHaveBeenCalled();
  });
});
