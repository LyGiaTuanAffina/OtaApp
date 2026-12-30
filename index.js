/**
 * @format
 */

// Phải đứng trước App để có hiệu lực trước khi App dùng ảnh
import './ota-asset';
import './ota-update';
import { AppRegistry } from 'react-native';
import App from './App';
import { name as appName } from './app.json';

AppRegistry.registerComponent(appName, () => App);
