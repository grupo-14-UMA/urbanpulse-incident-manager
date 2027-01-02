import { useHeaderHeight } from 'expo-router/react-navigation';
import { Platform } from 'react-native';

// Height of the header that covers the top of the screen. It is transparent only on iOS
// (app/_layout.js): on Android the content already starts below it.
export function useTransparentHeaderHeight() {
  const headerHeight = useHeaderHeight();
  return Platform.OS === 'ios' ? headerHeight : 0;
}
