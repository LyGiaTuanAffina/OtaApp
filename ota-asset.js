import { Image, Platform } from 'react-native';

// Bundle OTA chỉ có JS, nhưng React Native mặc định tìm ảnh cạnh file bundle.
// Chuyển sang lấy ảnh có sẵn trong APK
if (Platform.OS === 'android' && !__DEV__) {
  Image.resolveAssetSource.setCustomSourceTransformer(resolver =>
    resolver.resourceIdentifierWithoutScale(),
  );
}
