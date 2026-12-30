import { Alert } from 'react-native';
import NativeOtaUpdate from './specs/NativeOtaUpdate';

// Bundle mới tải xong thì báo cho người dùng, lần mở app tới sẽ dùng bundle đó
NativeOtaUpdate?.waitForUpdate().then(() => {
  Alert.alert(
    'App đã được cập nhật',
    'Phiên bản mới sẽ được dùng ở lần mở app tiếp theo.',
  );
});
