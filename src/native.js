import { Capacitor } from '@capacitor/core';
import { App } from '@capacitor/app';
import { LocalNotifications } from '@capacitor/local-notifications';
window.Native = { isNative: Capacitor.isNativePlatform(), App, LocalNotifications };
