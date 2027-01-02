/* global afterEach, beforeEach, describe, expect, jest, test */
import { act } from 'react';
import { Platform } from 'react-native';
import { createRoot } from 'test-renderer';

import TechnicianSummaryScreen from '../app/technician-summary';
import { getDashboardIndicators, getIncidentsWithinBounds } from './api';

let mockRole = 'TECHNICIAN';
let mockMapProps;
let mockFocus;

jest.mock('expo-router', () => ({
  Redirect: () => null,
  useFocusEffect: (callback) => {
    const { useEffect } = require('react');
    useEffect(() => {
      mockFocus.add(callback);
      const blur = callback();
      return () => {
        mockFocus.delete(callback);
        blur?.();
      };
    }, [callback]);
  },
  useRouter: () => ({ push: jest.fn() }),
}));

jest.mock('expo-router/react-navigation', () => ({ useHeaderHeight: () => 100 }));
jest.mock('react-native', () => ({
  Platform: { OS: 'ios' },
  ActivityIndicator: () => null,
  Pressable: ({ onPress, children }) => <button onClick={onPress}>{children}</button>,
  ScrollView: ({ children, style }) => <div style={style}>{children}</div>,
  StyleSheet: { absoluteFill: {}, create: (styles) => styles },
  Text: ({ children }) => <span>{children}</span>,
  View: ({ children }) => <div>{children}</div>,
}));

jest.mock('react-native-maps', () => {
  const { forwardRef, useImperativeHandle } = require('react');
  const MapView = forwardRef(({ children, onMapReady, onRegionChangeComplete }, ref) => {
    useImperativeHandle(ref, () => ({
      getMapBoundaries: async () => ({
        northEast: { latitude: 37.4, longitude: -4.4 },
        southWest: { latitude: 36.6, longitude: -4.8 },
      }),
    }));
    const { useEffect } = require('react');
    useEffect(() => { mockMapProps = { onRegionChangeComplete }; }, [onRegionChangeComplete]);
    // The native map reports that it is ready only once.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    useEffect(() => onMapReady(), []);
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
  canRetryRead: (error) => error?.kind !== 'forbidden',
  getDashboardIndicators: jest.fn(),
  getIncidentsWithinBounds: jest.fn(),
}));

// The two requests return different figures, so mixing them up fails the tests.
const allTimeFigures = {
  byStatus: [
    { status: 'ASSIGNED', count: 2 },
    { status: 'IN_PROGRESS', count: 3 },
  ],
  resolvedInPeriod: 40,
  avgResolutionHours: 95.5,
  byCategory: [],
};
const thisMonthFigures = {
  byStatus: [
    { status: 'ASSIGNED', count: 11 },
    { status: 'IN_PROGRESS', count: 12 },
  ],
  resolvedInPeriod: 4,
  avgResolutionHours: 9.5,
  byCategory: [],
};
const MONTH = {
  createdAfter: new Date(2026, 11, 1).toISOString(),
  createdBefore: new Date(2027, 0, 1).toISOString(),
};
const TRUNCATED_TEXT = 'Acerca el mapa para ver más incidencias de esta zona.';

describe('Mi resumen del técnico', () => {
  let root;

  beforeEach(() => {
    // December, so the end of the month is also a change of year.
    jest.useFakeTimers({ now: new Date(2026, 11, 15, 12) });
    mockRole = 'TECHNICIAN';
    mockFocus = new Set();
    getDashboardIndicators.mockReset();
    getIncidentsWithinBounds.mockReset();
    getDashboardIndicators.mockImplementation(async (filters) => (
      filters.createdAfter && filters.createdBefore ? thisMonthFigures : allTimeFigures
    ));
    getIncidentsWithinBounds.mockResolvedValue({ incidents: [], truncated: false });
    root = createRoot();
  });

  afterEach(async () => {
    await act(async () => root.unmount());
    jest.useRealTimers();
  });

  async function render() {
    await act(async () => root.render(<TechnicianSummaryScreen />));
    await wait(250);
  }

  function wait(ms) {
    return act(async () => jest.advanceTimersByTimeAsync(ms));
  }

  function returnToScreen() {
    return act(async () => mockFocus.forEach((callback) => callback()));
  }

  function textsOf(container) {
    return container.queryAll((node) => ['string', 'number'].includes(typeof node.props.children))
      .map((node) => node.props.children);
  }

  function visibleText() {
    return textsOf(root.container);
  }

  // Figures as shown, each value next to its label.
  function figures() {
    const labels = ['Asignadas', 'En curso', 'Resueltas este mes', 'Media de resolución'];
    return Object.fromEntries(root.container.queryAll((node) => node.type === 'div')
      .map(textsOf)
      .filter((texts) => texts.length === 2 && labels.includes(texts[1]))
      .map(([value, label]) => [label, value]));
  }

  function press(label) {
    const button = root.container.queryAll((node) => node.type === 'button' &&
      node.queryAll((child) => child.props.children === label).length > 0)[0];
    expect(button).toBeDefined();
    return act(async () => button.props.onClick());
  }

  const shownFigures = {
    Asignadas: 2, 'En curso': 3, 'Resueltas este mes': 4, 'Media de resolución': '9,5 h',
  };

  test('shows each figure from its own request', async () => {
    await render();
    expect(figures()).toEqual(shownFigures);
    expect(getDashboardIndicators.mock.calls).toEqual([[{}], [MONTH]]);
    expect(getIncidentsWithinBounds).toHaveBeenLastCalledWith(
      { west: -4.8, south: 36.6, east: -4.4, north: 37.4 },
      expect.objectContaining({ status: undefined, priority: undefined }),
    );
  });

  test.each([['ios', 108], ['android', 8]])('places the panel below the header on %s', async (os, top) => {
    Platform.OS = os;
    await render();
    const panel = root.container.queryAll((node) => Array.isArray(node.props.style))[0];
    expect(Object.assign({}, ...panel.props.style).top).toBe(top);
  });

  test('shows zero figures and an empty map message when the technician has no work', async () => {
    getDashboardIndicators.mockResolvedValue({
      byStatus: [], resolvedInPeriod: 0, avgResolutionHours: null, byCategory: [],
    });
    await render();
    expect(visibleText()).toContain('Todavía no tienes trabajos abiertos asignados.');
    expect(figures()).toEqual({
      Asignadas: 0, 'En curso': 0, 'Resueltas este mes': 0, 'Media de resolución': '—',
    });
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
    expect(getDashboardIndicators.mock.calls.slice(2)).toEqual([
      [{ priority: 'HIGH' }],
      [{ priority: 'HIGH', ...MONTH }],
    ]);
  });

  test('says that the priority filter leaves no open work', async () => {
    await render();
    getDashboardIndicators.mockResolvedValue({ ...thisMonthFigures, byStatus: [] });
    await press('Urgente');
    expect(visibleText()).toContain('No tienes trabajos abiertos con esa prioridad.');
    expect(visibleText()).not.toContain('Todavía no tienes trabajos abiertos asignados.');
  });

  test('keeps the figures when a reload fails', async () => {
    await render();
    getDashboardIndicators.mockRejectedValue(new Error('No hay conexión.'));
    await returnToScreen();
    expect(visibleText()).toContain('No hay conexión.');
    expect(visibleText()).toContain('Reintentar');
    expect(figures()).toEqual(shownFigures);
  });

  test('does not show the figures of another priority when the filtered load fails', async () => {
    await render();
    getDashboardIndicators.mockRejectedValue(new Error('No hay conexión.'));
    await press('Alta');
    expect(visibleText()).toContain('No hay conexión.');
    expect(figures()).toEqual({});
  });

  test('does not offer a retry for an error that it cannot fix', async () => {
    const forbidden = Object.assign(new Error('No tienes permiso para hacer esto.'), { kind: 'forbidden' });
    getDashboardIndicators.mockRejectedValue(forbidden);
    getIncidentsWithinBounds.mockRejectedValue(forbidden);
    await render();
    expect(visibleText().filter((text) => text === forbidden.message)).toHaveLength(2);
    expect(visibleText()).not.toContain('Reintentar');
  });

  test('asks to zoom in when the map has more work than it shows', async () => {
    await render();
    expect(visibleText()).not.toContain(TRUNCATED_TEXT);
    getIncidentsWithinBounds.mockResolvedValue({ incidents: [], truncated: true });
    await returnToScreen();
    expect(visibleText()).toContain(TRUNCATED_TEXT);
  });

  test('sends a single map request after several quick moves', async () => {
    await render();
    getIncidentsWithinBounds.mockClear();
    await act(async () => mockMapProps.onRegionChangeComplete());
    await wait(200);
    await act(async () => mockMapProps.onRegionChangeComplete());
    await wait(200);
    expect(getIncidentsWithinBounds).not.toHaveBeenCalled();
    await wait(50);
    expect(getIncidentsWithinBounds).toHaveBeenCalledTimes(1);
  });

  test('shows an error and retries the figures', async () => {
    getDashboardIndicators.mockRejectedValueOnce(new Error('No hay conexión.'));
    await render();
    expect(visibleText()).toContain('No hay conexión.');
    await press('Reintentar');
    expect(getDashboardIndicators).toHaveBeenCalledTimes(4);
    expect(visibleText()).not.toContain('No hay conexión.');
    expect(figures()).toEqual(shownFigures);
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
    expect(visibleText()).toEqual([]);
    expect(getDashboardIndicators).not.toHaveBeenCalled();
    expect(getIncidentsWithinBounds).not.toHaveBeenCalled();
  });
});
