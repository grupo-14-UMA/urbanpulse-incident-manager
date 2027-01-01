import { Redirect, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, Image, Platform, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { getIncident, getIncidentHistory, getIncidentPhotoSource, getReport, uploadReportPhoto } from '../../src/api';
import { useAuth } from '../../src/AuthContext';
import { MAX_INCIDENT_PHOTOS, pickPhotoFromCamera, pickPhotoFromGallery } from '../../src/incidentPhotos';
import { statusLabel, categoryLabel } from '../../src/labels';
import { StatusHistory } from '../../src/StatusHistory';
import { COLORS } from '../../src/theme';
import { useLoad } from '../../src/useLoad';

export default function ReportDetailScreen() {
  const { status, session } = useAuth();
  const { id } = useLocalSearchParams();
  if (status === 'restoring') return <View style={styles.centered}><ActivityIndicator color={COLORS.primary} /></View>;
  if (status !== 'signedIn' || session.user.role !== 'CITIZEN') return <Redirect href="/" />;
  return <ReportDetail id={id} />;
}

function ReportDetail({ id }) {
  const report = useLoad(() => getReport(id));
  if (report.status === 'loading') {
    return <View style={styles.centered}><ActivityIndicator color={COLORS.primary} /></View>;
  }
  if (report.status === 'error' || !report.data) {
    return <View style={styles.centered}><Text style={styles.value}>{report.error?.message || 'No se pudo cargar el reporte.'}</Text></View>;
  }

  return <ReportDetails ownReport={report.data} reloadReport={report.reload} />;
}

function ReportDetails({ ownReport, reloadReport }) {
  const insets = useSafeAreaInsets();
  const [pendingPhoto, setPendingPhoto] = useState(null);
  const [photoMessage, setPhotoMessage] = useState(null);
  const [photoBusy, setPhotoBusy] = useState(false);
  const incident = useLoad(() => getIncident(ownReport.incidentId));
  const history = useLoad(() => getIncidentHistory(ownReport.incidentId));
  const status = incident.data?.status || ownReport.incidentStatus;
  const technicianPhotos = (incident.data?.photos || []).filter((photo) => photo.fromTechnician);

  async function pickPhoto(source) {
    if (photoBusy) return;
    setPhotoMessage(null);
    try {
      const result = source === 'camera' ? await pickPhotoFromCamera() : await pickPhotoFromGallery();
      if (result.status === 'denied') setPhotoMessage(result.message);
      if (result.status === 'picked') setPendingPhoto(result.photo);
    } catch (error) {
      setPhotoMessage(error?.message || 'No se pudo preparar la foto. Inténtalo de nuevo.');
    }
  }

  async function uploadPhoto() {
    if (!pendingPhoto || photoBusy) return;
    setPhotoBusy(true);
    setPhotoMessage(null);
    try {
      await uploadReportPhoto(ownReport.id, pendingPhoto);
      setPendingPhoto(null);
      setPhotoMessage('La foto se ha añadido a tu reporte.');
      reloadReport();
    } catch (error) {
      setPhotoMessage(error?.message || 'No se pudo subir la foto. Inténtalo de nuevo.');
    } finally {
      setPhotoBusy(false);
    }
  }

  return (
    <ScrollView style={styles.screen} contentContainerStyle={[styles.content, { paddingBottom: insets.bottom + 24 }]} contentInsetAdjustmentBehavior={Platform.OS === 'ios' ? 'automatic' : undefined}>
      <Text style={styles.title}>{ownReport.title}</Text>
      <Text style={styles.label}>Estado de la incidencia</Text>
      <Text style={styles.value}>{statusLabel(status)}</Text>
      {incident.error && <Text style={styles.value}>No se pudieron cargar las fotos del técnico. {incident.error.message}</Text>}
      {ownReport.mergedFromIncidentId && <Text style={styles.merged}>Se ha unido a otra incidencia</Text>}
      <Text style={styles.label}>Mi descripción</Text>
      <Text style={styles.value}>{ownReport.description}</Text>
      <Text style={styles.label}>Categoría</Text>
      <Text style={styles.value}>{categoryLabel(ownReport.categoryName)}</Text>
      <Text style={styles.label}>Fecha de mi reporte</Text>
      <Text style={styles.value}>{new Date(ownReport.createdAt).toLocaleString('es-ES')}</Text>
      <Text style={styles.label}>Mis fotos ({ownReport.photos.length})</Text>
      {ownReport.photos.map((photo) => (
        <Image key={photo.id} source={getIncidentPhotoSource(photo.url)} style={styles.photo} resizeMode="cover" />
      ))}
      {ownReport.photos.length === 0 && <Text style={styles.value}>Este reporte no tiene fotos.</Text>}
      {ownReport.photos.length < MAX_INCIDENT_PHOTOS && (
        <View style={styles.photoActions}>
          <Text style={styles.value}>Puedes añadir fotos a tu reporte ({ownReport.photos.length}/{MAX_INCIDENT_PHOTOS}).</Text>
          <View style={styles.photoButtons}>
            <Pressable style={styles.photoButton} onPress={() => pickPhoto('camera')} disabled={photoBusy} accessibilityRole="button">
              <Text style={styles.photoButtonText}>Tomar foto</Text>
            </Pressable>
            <Pressable style={styles.photoButton} onPress={() => pickPhoto('gallery')} disabled={photoBusy} accessibilityRole="button">
              <Text style={styles.photoButtonText}>Elegir de galería</Text>
            </Pressable>
          </View>
          {pendingPhoto && (
            <View style={styles.pendingPhoto}>
              <Image source={{ uri: pendingPhoto.uri }} style={styles.photo} resizeMode="cover" />
              <Pressable style={styles.uploadButton} onPress={uploadPhoto} disabled={photoBusy} accessibilityRole="button">
                {photoBusy ? <ActivityIndicator color={COLORS.onPrimary} /> : <Text style={styles.uploadButtonText}>Subir foto</Text>}
              </Pressable>
            </View>
          )}
          {photoMessage && <Text accessibilityRole="alert" style={styles.photoMessage}>{photoMessage}</Text>}
        </View>
      )}
      <Text style={styles.label}>Fotos del técnico</Text>
      {technicianPhotos.map((photo) => (
        <Image key={photo.id} source={getIncidentPhotoSource(photo.url)} style={styles.photo} resizeMode="cover" />
      ))}
      {technicianPhotos.length === 0 && <Text style={styles.value}>El técnico todavía no ha añadido fotos.</Text>}
      <StatusHistory changes={Array.isArray(history.data) ? history.data : []} loading={history.status === 'loading'} error={history.error} onRetry={history.reload} />
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: COLORS.surface },
  centered: { flex: 1, alignItems: 'center', justifyContent: 'center', padding: 24 },
  content: { padding: 16 },
  title: { color: COLORS.text, fontSize: 24, fontWeight: '700' },
  label: { marginTop: 16, marginBottom: 5, color: COLORS.text, fontWeight: '600' },
  value: { color: COLORS.text, fontSize: 16, lineHeight: 24 },
  merged: { marginTop: 8, color: COLORS.textMuted },
  photo: { width: '100%', height: 220, marginTop: 8, borderRadius: 8, backgroundColor: COLORS.surfaceMuted },
  photoActions: { marginTop: 10, gap: 8 },
  photoButtons: { flexDirection: 'row', gap: 8 },
  photoButton: { flex: 1, alignItems: 'center', borderWidth: 1, borderColor: COLORS.primary, borderRadius: 8, paddingVertical: 10 },
  photoButtonText: { color: COLORS.primary, fontWeight: '600' },
  pendingPhoto: { gap: 8 },
  uploadButton: { alignItems: 'center', backgroundColor: COLORS.primary, borderRadius: 8, paddingVertical: 12 },
  uploadButtonText: { color: COLORS.onPrimary, fontWeight: '600' },
  photoMessage: { color: COLORS.text, lineHeight: 22 },
});
