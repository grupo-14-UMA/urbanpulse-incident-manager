/* global beforeEach, expect, jest, test */

import * as SecureStore from 'expo-secure-store';

import { readSession, saveSession } from './session';

jest.mock('expo-secure-store', () => ({
  getItemAsync: jest.fn(),
  setItemAsync: jest.fn(),
  deleteItemAsync: jest.fn(),
}));

const session = {
  token: 'token',
  expiresAt: '2026-12-31T10:00:00Z',
  user: {
    id: '019b5c3e-7a10-7c42-8f1b-6d2e9f3a21bc',
    name: 'Ana García',
    email: 'ana@mail.com',
    role: 'CITIZEN',
  },
};

beforeEach(() => jest.clearAllMocks());

test('restores a saved session', async () => {
  await saveSession(session);
  SecureStore.getItemAsync.mockResolvedValue(SecureStore.setItemAsync.mock.calls[0][1]);

  await expect(readSession()).resolves.toEqual(session);
});

test('discards a session stored with an integer user id, so the user logs in again', async () => {
  SecureStore.getItemAsync.mockResolvedValue(JSON.stringify({ ...session, user: { ...session.user, id: 42 } }));

  await expect(readSession()).resolves.toBeNull();
  expect(SecureStore.deleteItemAsync).toHaveBeenCalledTimes(1);
});
