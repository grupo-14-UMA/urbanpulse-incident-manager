import { Redirect, useFocusEffect, useRouter } from 'expo-router';
import { useCallback, useRef, useState } from 'react';
import { ActivityIndicator, FlatList, Platform, Pressable, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { canRetryRead, getMyReports } from '../../src/api';
import { useAuth } from '../../src/AuthContext';
import { statusLabel } from '../../src/labels';
import { COLORS } from '../../src/theme';

export default function MyIncidentsScreen() {
  const { status, session } = useAuth();

  if (status === 'restoring') {
    return <View style={styles.centered}><ActivityIndicator size="large" color={COLORS.primary} /></View>;
  }
  if (status !== 'signedIn' || session.user.role !== 'CITIZEN') {
    return <Redirect href="/" />;
  }

  return <MyIncidentsList key={session.user.id} />;
}

function MyIncidentsList() {
  const insets = useSafeAreaInsets();
  const router = useRouter();
  const activeRequest = useRef(null);
  const [result, setResult] = useState(null);
  const [loading, setLoading] = useState(true);
  const [failure, setFailure] = useState(null);

  const loadPage = useCallback(async (page) => {
    if (page > 0 && activeRequest.current) return;
    activeRequest.current?.abort();
    const request = new AbortController();
    activeRequest.current = request;
    setLoading(true);
    setFailure(null);

    try {
      const next = await getMyReports({ page, signal: request.signal });
      if (request.signal.aborted) return;
      setResult((current) => {
        if (page === 0) return next;
        const loaded = new Set(current.reports.map(({ id }) => id));
        return {
          ...next,
          reports: [...current.reports, ...next.reports.filter(({ id }) => !loaded.has(id))],
        };
      });
    } catch (error) {
      if (!request.signal.aborted) setFailure({ page, error });
    } finally {
      if (!request.signal.aborted) {
        activeRequest.current = null;
        setLoading(false);
      }
    }
  }, []);

  useFocusEffect(useCallback(() => {
    loadPage(0);
    return () => {
      activeRequest.current?.abort();
      activeRequest.current = null;
    };
  }, [loadPage]));

  const notice = failure && (
    <View style={styles.notice}>
      <Text accessibilityRole="alert" style={styles.message}>
        {failure.error?.message || 'No se pudieron cargar tus incidencias.'}
      </Text>
      {canRetryRead(failure.error) && (
        <Pressable onPress={() => loadPage(failure.page)} accessibilityRole="button">
          <Text style={styles.retryText}>Reintentar</Text>
        </Pressable>
      )}
    </View>
  );
  let footer = null;
  if (loading) {
    footer = <ActivityIndicator style={styles.footer} color={COLORS.primary} />;
  } else if (failure?.page > 0) {
    footer = notice;
  } else if (!failure && result?.hasMore) {
    footer = (
      <Pressable
        style={({ pressed }) => [styles.loadMoreButton, pressed && styles.buttonPressed]}
        onPress={() => loadPage(result.page + 1)}
        accessibilityRole="button"
      >
        <Text style={styles.loadMoreButtonText}>Cargar más incidencias</Text>
      </Pressable>
    );
  }

  return (
    <FlatList
      style={styles.screen}
      contentContainerStyle={[styles.list, { paddingBottom: insets.bottom + 24 }]}
      contentInsetAdjustmentBehavior={Platform.OS === 'ios' ? 'automatic' : undefined}
      data={result?.reports}
      keyExtractor={(report) => String(report.id)}
      renderItem={({ item }) => (
        <Pressable style={styles.reportCard} onPress={() => router.push(`/reports/${item.id}`)} accessibilityRole="button">
          <Text style={styles.reportTitle}>{item.title}</Text>
          <Text style={styles.reportStatus}>{statusLabel(item.incidentStatus)}</Text>
          {item.mergedFromIncidentId && <Text style={styles.mergedNotice}>Se ha unido a otra incidencia</Text>}
          <Text style={styles.openDetails}>Ver detalles ›</Text>
        </Pressable>
      )}
      ItemSeparatorComponent={ListSeparator}
      ListEmptyComponent={result && !loading && !failure ? (
        <Text style={styles.message}>Todavía no has enviado ningún reporte.</Text>
      ) : null}
      ListHeaderComponent={failure?.page === 0 ? notice : null}
      ListFooterComponent={footer}
    />
  );
}

function ListSeparator() {
  return <View style={styles.separator} />;
}

const styles = StyleSheet.create({
  screen: {
    flex: 1,
    backgroundColor: COLORS.surface,
  },
  centered: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  message: {
    color: COLORS.text,
    fontSize: 16,
    lineHeight: 24,
    textAlign: 'center',
  },
  notice: {
    marginVertical: 12,
    padding: 12,
    borderRadius: 8,
    backgroundColor: COLORS.errorSoft,
  },
  retryText: {
    marginTop: 6,
    textAlign: 'center',
    color: COLORS.primary,
    fontWeight: '600',
  },
  list: {
    padding: 24,
  },
  reportCard: {
    padding: 16,
    borderRadius: 16,
    backgroundColor: COLORS.surfaceMuted,
  },
  reportTitle: {
    color: COLORS.text,
    fontSize: 17,
    fontWeight: '700',
  },
  reportStatus: {
    marginTop: 8,
    color: COLORS.primary,
    fontWeight: '600',
  },
  mergedNotice: {
    marginTop: 6,
    color: COLORS.textMuted,
  },
  openDetails: {
    marginTop: 10,
    color: COLORS.primary,
    fontWeight: '600',
    textAlign: 'right',
  },
  separator: {
    height: 12,
  },
  footer: {
    marginTop: 12,
  },
  loadMoreButton: {
    marginTop: 12,
    alignItems: 'center',
    borderRadius: 8,
    paddingVertical: 12,
    backgroundColor: COLORS.primary,
  },
  loadMoreButtonText: {
    color: COLORS.onPrimary,
    fontWeight: '600',
  },
  buttonPressed: {
    opacity: 0.75,
  },
});
