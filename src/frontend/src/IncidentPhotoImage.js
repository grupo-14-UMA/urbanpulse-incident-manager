import { useEffect, useState } from 'react';
import { ActivityIndicator, Image, Pressable, StyleSheet, Text, View } from 'react-native';

import { downloadIncidentPhoto } from './api';
import { COLORS } from './theme';

// Downloads the photo itself so that the session token never reaches the photo storage.
export function IncidentPhotoImage({ photo, index }) {
  const photoUrl = typeof photo.url === 'string' ? photo.url : '';
  const [photoState, setPhotoState] = useState({ status: 'loading', uri: null });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let active = true;
    let downloadedFile = null;
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 20000);

    console.info(`[photos] Iniciando descarga autenticada de la foto ${index + 1}.`);
    downloadIncidentPhoto(photoUrl, { signal: controller.signal })
      .then((file) => {
        downloadedFile = file;
        if (active) {
          setPhotoState({ status: 'ready', uri: file.uri });
        } else {
          removeTemporaryPhoto(file);
        }
      })
      .catch((error) => {
        if (active) {
          const message = typeof error?.message === 'string'
            ? error.message.replace(/https?:\/\/\S+/gi, '<photo-url>').slice(0, 160)
            : '';
          console.warn('[photos] No se pudo preparar una foto para mostrarla' + (message ? ': ' + message : ''));
          setPhotoState({ status: 'error', uri: null });
        }
      });

    return () => {
      active = false;
      clearTimeout(timeout);
      controller.abort();
      if (downloadedFile) {
        removeTemporaryPhoto(downloadedFile);
      }
    };
  }, [photoUrl, attempt, index]);

  return (
    <View style={styles.photoFrame}>
      {photoState.uri && (
        <Image
          key={photoState.uri}
          source={{ uri: photoState.uri }}
          style={styles.photoImage}
          resizeMode="cover"
          accessibilityLabel={`Foto ${index + 1} de la incidencia`}
          onLoad={() => {
            console.info(`[photos] Foto ${index + 1} mostrada en el detalle.`);
            setPhotoState((current) => ({ ...current, status: 'displayed' }));
          }}
          onError={(event) => {
            const message = typeof event?.nativeEvent?.error === 'string'
              ? event.nativeEvent.error.replace(/https?:\/\/\S+/gi, '<photo-url>').slice(0, 160)
              : '';
            console.warn('[photos] No se pudo mostrar una foto de incidencia' + (message ? ': ' + message : ''));
            setPhotoState({ status: 'error', uri: null });
          }}
        />
      )}
      {photoState.status === 'loading' && (
        <View style={styles.photoLoading}>
          <ActivityIndicator color={COLORS.primary} />
          <Text style={styles.photoErrorText}>Cargando foto…</Text>
        </View>
      )}
      {photoState.status === 'error' && (
        <View style={styles.photoError}>
          <Text style={styles.photoErrorText}>No se pudo cargar esta foto.</Text>
          <Pressable
            onPress={() => {
              setPhotoState({ status: 'loading', uri: null });
              setAttempt((current) => current + 1);
            }}
            accessibilityRole="button"
          >
            <Text style={styles.photoRetryText}>Reintentar</Text>
          </Pressable>
        </View>
      )}
    </View>
  );
}

function removeTemporaryPhoto(file) {
  try {
    file.delete();
  } catch {
    // The cache may have been cleared by the operating system already.
  }
}

const styles = StyleSheet.create({
  photoFrame: {
    width: '100%',
    height: 200,
    position: 'relative',
    borderRadius: 8,
    overflow: 'hidden',
    borderWidth: 1,
    borderColor: COLORS.border,
    backgroundColor: COLORS.surfaceMuted,
  },
  photoImage: {
    width: '100%',
    height: '100%',
    flex: 1,
    zIndex: 1,
    backgroundColor: 'transparent',
  },
  photoError: {
    ...StyleSheet.absoluteFillObject,
    alignItems: 'center',
    justifyContent: 'center',
    padding: 12,
    backgroundColor: COLORS.surfaceMuted,
  },
  photoLoading: {
    ...StyleSheet.absoluteFillObject,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
    backgroundColor: COLORS.surfaceMuted,
  },
  photoErrorText: {
    color: COLORS.textMuted,
    fontSize: 14,
    textAlign: 'center',
  },
  photoRetryText: {
    marginTop: 8,
    color: COLORS.primary,
    fontSize: 14,
    fontWeight: '600',
  },
});
