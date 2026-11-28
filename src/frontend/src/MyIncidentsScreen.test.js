/* global afterEach, beforeEach, describe, expect, jest, test */
import { act } from 'react';
import { createRoot } from 'test-renderer';

import MyIncidentsScreen from '../app/incidents/mine';
import { getMyIncidents } from './api';

let mockFocused;

jest.mock('expo-router', () => ({
  useFocusEffect: (callback) => {
    const { useEffect } = require('react');
    const focused = mockFocused;
    useEffect(() => (focused ? callback() : undefined), [callback, focused]);
  },
  useRouter: () => ({ push: jest.fn() }),
}));

jest.mock('react-native', () => ({
  ActivityIndicator: () => null,
  FlatList: ({ data = [], keyExtractor, renderItem, ListHeaderComponent, ListFooterComponent }) => {
    const { Fragment } = require('react');
    return (
      <div>
        {ListHeaderComponent}
        {data.map((item) => (
          <Fragment key={keyExtractor(item)}>{renderItem({ item })}</Fragment>
        ))}
        {ListFooterComponent}
      </div>
    );
  },
  Platform: { OS: 'ios' },
  Pressable: ({ onPress, children }) => <button onClick={onPress}>{children}</button>,
  StyleSheet: { create: (styles) => styles },
  Text: ({ children }) => <span>{children}</span>,
  View: ({ children }) => <div>{children}</div>,
}));

jest.mock('react-native-safe-area-context', () => ({ useSafeAreaInsets: () => ({ bottom: 0 }) }));
jest.mock('./AuthContext', () => ({
  useAuth: () => ({ status: 'signedIn', session: { user: { id: 1, role: 'CITIZEN' } } }),
}));
jest.mock('./IncidentCard', () => ({ IncidentCard: ({ incident }) => <div>{incident.title}</div> }));
jest.mock('./api', () => ({
  canRetryRead: () => true,
  getMyIncidents: jest.fn(),
}));

const firstPage = { page: 0, hasMore: true, incidents: [{ id: 1, title: 'Farola' }] };
const secondPage = { page: 1, hasMore: false, incidents: [{ id: 2, title: 'Bache' }] };
const loadError = Object.assign(new Error('No hay conexión.'), { kind: 'connection' });

describe('Mis incidencias', () => {
  let root;

  beforeEach(() => {
    mockFocused = true;
    getMyIncidents.mockReset();
    root = createRoot();
  });

  afterEach(async () => {
    await act(async () => root.unmount());
  });

  function render() {
    return act(async () => root.render(<MyIncidentsScreen />));
  }

  function press(label) {
    const [button] = root.container.queryAll((node) =>
      node.type === 'button' && node.queryAll((child) => child.props.children === label).length > 0);
    expect(button).toBeDefined();
    return act(async () => { button.props.onClick(); });
  }

  function visibleText() {
    return root.container.queryAll((node) => typeof node.props.children === 'string')
      .map((node) => node.props.children);
  }

  test('keeps existing cards on append and refresh failures and retries the failed page', async () => {
    getMyIncidents
      .mockResolvedValueOnce(firstPage)
      .mockRejectedValueOnce(loadError)
      .mockResolvedValueOnce(secondPage)
      .mockRejectedValueOnce(loadError)
      .mockResolvedValueOnce(firstPage);

    await render();
    await press('Cargar más incidencias');
    expect(visibleText()).toContain('Farola');
    expect(visibleText()).toContain('No hay conexión.');

    await press('Reintentar');
    expect(getMyIncidents).toHaveBeenLastCalledWith(expect.objectContaining({ page: 1 }));
    expect(visibleText()).toContain('Bache');

    mockFocused = false;
    await render();
    mockFocused = true;
    await render();
    expect(visibleText()).toContain('Farola');
    expect(visibleText()).toContain('Bache');
    expect(visibleText()).toContain('No hay conexión.');

    await press('Reintentar');
    expect(getMyIncidents).toHaveBeenLastCalledWith(expect.objectContaining({ page: 0 }));
    expect(visibleText()).toContain('Farola');
    expect(visibleText()).not.toContain('Bache');
  });

  test('ignores a page that completes after a new focus refresh', async () => {
    let finishAppend;
    getMyIncidents
      .mockResolvedValueOnce(firstPage)
      .mockImplementationOnce(() => new Promise((resolve) => { finishAppend = resolve; }))
      .mockResolvedValueOnce(firstPage);

    await render();
    await press('Cargar más incidencias');
    const { signal } = getMyIncidents.mock.calls[1][0];
    mockFocused = false;
    await render();
    mockFocused = true;
    await render();

    expect(signal.aborted).toBe(true);
    await act(async () => finishAppend(secondPage));
    expect(visibleText()).toContain('Farola');
    expect(visibleText()).not.toContain('Bache');
  });
});
