import { Capacitor, registerPlugin } from '@capacitor/core';
import { App } from '@capacitor/app';
import { LocalNotifications } from '@capacitor/local-notifications';
const TimerNative = registerPlugin('TimerNative');
window.Native = { isNative: Capacitor.isNativePlatform(), App, LocalNotifications, TimerNative };
