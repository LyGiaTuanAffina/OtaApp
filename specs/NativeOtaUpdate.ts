import type { TurboModule } from 'react-native';
import { TurboModuleRegistry } from 'react-native';

export interface Spec extends TurboModule {
  /** Trả về id khi bundle mới tải xong. Không có bản mới thì không bao giờ trả về. */
  waitForUpdate(): Promise<string>;
}

// Dùng get thay vì getEnforcing: APK cũ và iOS không có module này, bundle mới chạy
// trên đó vẫn phải mở được
export default TurboModuleRegistry.get<Spec>('OtaUpdate');
