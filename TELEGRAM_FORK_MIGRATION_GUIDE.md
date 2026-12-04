# Telegram AI Auto-Answer Fork — Evergreen Migration & Maintenance Guide

> **Purpose:** This document is a permanent blueprint for migrating all custom AI Voice/Video Call features to any **future updated official Telegram Android fork** (`DrKLO/Telegram`).  
> Because 100% of our feature logic lives inside `TMessagesProj/src/main/java/org/telegram/custom/` and upstream files only hold **24 tiny 1–3 line pointers**, upgrading to a newer Telegram release takes minutes without rewriting core logic or touching C++/NDK (`jni/`).

---

## 1. Golden Architecture Rules (Do Not Break These)

1. **Zero Feature Logic in Upstream Files:** Every new class, UI screen, audio/video bridge, WebSocket client, and store lives strictly inside:
   - `TMessagesProj/src/main/java/org/telegram/custom/`
2. **Only Minimal `CUSTOM_HOOK_START` / `CUSTOM_HOOK_END` Pointers in Upstream Files:** Upstream Telegram files contain ONLY `// CUSTOM_HOOK_START` ... `// CUSTOM_HOOK_END` single/three-line delegations into `org.telegram.custom.aicall.AiCallHooks`.
3. **ZERO C++/NDK (`TMessagesProj/jni/`) Edits:** Audio and video interception happens 100% in Java (`WebRtcAudioTrack.java`, `WebRtcAudioRecord.java`, `VideoCapturerDevice.java`). This keeps native `.so` compilation identical to upstream so prebuilt `.so` CI caching stays intact (~5–6 min APK builds instead of 50+ min!).
4. **Backup Registry:** Also keep [CUSTOM_HOOKS_REGISTRY.md](./CUSTOM_HOOKS_REGISTRY.md) and [AI_CALL_ARCHITECTURE.md](./AI_CALL_ARCHITECTURE.md) updated whenever a hook changes.

---

## 2. Complete Custom Code Folder (Copy Verbatim to New Fork)

Copy the entire folder below as-is into the new Telegram fork at `TMessagesProj/src/main/java/org/telegram/custom/`:

### A. Core Control, Config & Hook Router (`org.telegram.custom.aicall`)
| File | Responsibility |
|---|---|
| `AiCallHooks.java` | Central entry point called by all upstream Telegram hooks (Settings, Profile, Chat, Notifications, VoIP UI, WebRTC Audio/Video) |
| `AiCallController.java` | Call lifecycle state machine (`IDLE`, `RINGING_TIMER`, `AI_HANDLING`, `OWNER_HANDLING`), 0–60s delay timer, outgoing AI goal tracking, post-call finalizer trigger |
| `AiCallSessionState.java` | Thread-safe live call flags (`isAiActive`, `isVideo`, `isAnonymousListenIn`, `isRecordingActive`, `isTranscriptBuffering`, transcript buffer) |
| `AiCallActionBus.java` | Local event/action dispatcher (`ACTION_TAKE_OVER`, `ACTION_HANDOVER_TO_AI`, `ACTION_TOGGLE_LISTEN_IN`, `ACTION_TOGGLE_RECORDING`, `ACTION_END_CALL`, `ACTION_SEND_RECORDING_TO_SAVED_MESSAGES`) |
| `AiCallConfig.java` | Persistent SharedPreferences: ON/OFF, 0–60s ring delay, 7 pre-built profiles, 30 studio voices, 8 emotions + custom emotion, Video Cartoon Avatar toggle, Owner Data, BYOK API key, Gemini Live model presets |

### B. Live Voice, Video & Audio Engine (`org.telegram.custom.aicall`)
| File | Responsibility |
|---|---|
| `AiAudioBridge.java` | Java WebRTC bridge: captures caller PCM in `onWebRtcPlayout`, injects AI PCM in `onWebRtcRecord`, computes `currentAiVoiceLevel` RMS for lip-sync, holds `WeakReference<View>` for remote video frames |
| `DualModelOrchestrator.java` | Streams 40ms 16 kHz caller PCM directly to user-selected Gemini Live model (`speakerWs`) while AI active + sends 2.5s video frames during video calls; runs silent `gemini-2.5-flash-native-audio-preview-12-2025` listener (`listenerWs`) during Owner Takeover |
| `GeminiLiveSessionProvider.java` | Single-session Gemini Live provider fallback (also shares `DualModelOrchestrator.buildFastVadConfig()`) |
| `AiSessionProvider.java` | Provider interface (`startSession`, `onCallerPcm`, `onBargeIn`, `stopSession`) |
| `LocalAudioTestProvider.java` | Offline fallback tone/provider when no API key is configured |
| `AiCartoonVideoCapturer.java` | Pure-Java `org.webrtc.VideoCapturer` rendering animated 480x640 stylized female cartoon avatar at 15 FPS with blinking + voice lip-sync (no physical camera used) |
| `PcmResampler.java` | Pure-Java linear resampler, stereo/mono downmix, and `monoToChannels` upmix |
| `PcmRingBuffer.java` | 60s–120s jitter/playback ring buffer (`80ms` pre-buffer, `flushForPlayback()`, `clear()`) |
| `AiMonitorPlayer.java` | Standalone `AudioTrack` (`USAGE_MEDIA`) outside WebRTC voice engine so Android AEC never cancels AI voice during Anonymous Listen-In |
| `CallAudioRecorder.java` | Records mixed mono WAV call audio (`ai_call_recordings/call_<ts>_<id>.wav`) |
| `BackgroundTranscriptSession.java` | Background transcript helper for legacy/single handover sessions |

### C. Context Memory, Post-Call Summaries, Offline Queue & Saved Messages
| File | Responsibility |
|---|---|
| `CallContextMemory.java` | In-call chat entries (`CALLER`, `AI`, `OWNER`, `SYSTEM`), unique `#nc-call-r` serial ID generator, handover context builder |
| `CallerProfileStore.java` | Per-contact `Caller Data`, `History Data` list (up to 30 facts from past calls), and 2–3 line rolling memory |
| `AiCallHistoryStore.java` | Local offline JSON store (`ai_call_history/<serialId>.json`) storing metadata, transcript, summary, and WAV paths |
| `PostCallSummaryGenerator.java` | Generates Bengali text + Bengali `.wav` voice summary, updates `CallerProfileStore` History Data + auto-merges Caller Data via `gemini-2.5-flash`, persists offline retry queue (`ai_pending_summaries/`), and retries automatically when online |
| `SavedMessagesUploader.java` | Uploads Call Recording `.wav`, Bengali Voice Summary `.wav` (as direct `TLRPC.TL_document` via `FileLoader.MEDIA_DIR_AUDIO` to bypass `isInternalUri`), Text Summary, and chunked transcript to Saved Messages (`#nc-call-r`) |
| `SavedMessagesSyncManager.java` | Syncs `#nc-call-r` summaries, transcripts, and on-demand cloud `.wav` call/voice recordings from Telegram Saved Messages onto new devices |

### D. Native Telegram UI Screens (`org.telegram.custom.aicall`)
| File | Responsibility |
|---|---|
| `AiCallOverlayView.java` | Auto-shown dark Telegram VoIP cover over active calls (`stateWatcherRunnable` in `onAttachedToWindow`), compact floating minimize pill, asymmetric chat bubbles, circular VoIP bottom dock buttons |
| `AiCallSettingsActivity.java` | Telegram-native Settings screen: gradient AI Hero Card, 1-tap profile chips, colorful squircle icon rows, Video Cartoon Avatar switch, 30 studio voices, emotion & BYOK setup |
| `AiCallHistoryActivity.java` | Call Archive grouped 1 row per caller with call-count badge; triggers `PostCallSummaryGenerator.retryPendingJobsAsync()` |
| `AiCallerProfileActivity.java` | Per-caller Hub: Call by AI (Voice / Video), Caller Data editor + **"Create / Update Caller Data"** AI merger, History Data facts, and all recorded calls with that contact |
| `AiCallDetailActivity.java` | Two-tab Call Detail screen (`Recording & Chat` \| `বাংলা সামারি`) with WAV players, theme-adaptive chat bubbles, and quick Caller Note editor |
| `AiCallChatFragment.java` | Standalone live chat fragment launchable from notification (`ACTION_OPEN_CHAT_UI`) |

### E. 24/7 Background Keep-Alive, Watchdogs & Custom FCM (`org.telegram.custom.push`)
| File | Responsibility |
|---|---|
| `KeepAliveConfig.java` | Persistent preferences for 24/7 Keep-Alive toggle, cached FCM token, heartbeat timestamps, and restart counter |
| `DevicePowerHelper.java` | OEM detection + 1-tap Xiaomi/Redmi (MIUI/HyperOS), Oppo/Realme, Vivo, Samsung, Huawei Autostart, Battery "No Restrictions", Background Pop-up, and notification channel settings launchers |
| `KeepAliveController.java` | Promotes `NotificationsService` to silent `IMPORTANCE_MIN` `dataSync` foreground service, keeps AlarmManager + JobScheduler watchdogs active, and nudges MTProto connections |
| `KeepAliveJobService.java` | `JobService` (`9401` periodic 15m + `9402` immediate fallback) ensuring service and MTProto sockets survive process kills |
| `KeepAliveWatchdogReceiver.java` | `BroadcastReceiver` handling `BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `QUICKBOOT_POWERON`, and alarm watchdog ticks |
| `CustomFcmRouter.java` | Intercepts custom `"ranonex_type"` FCM payloads for high-priority alerts & wakeups while passing normal Telegram payloads to `PushListenerController` |
| `KeepAliveSettingsActivity.java` | Native Telegram settings UI with live status Hero Card, Redmi/OEM protection checklist, notification channel minimizer, and FCM diagnostics |

### F. Shared Support Packages (`org.telegram.custom.*`)
- `TMessagesProj/src/main/java/org/telegram/custom/features/FeatureManager.java`
- `TMessagesProj/src/main/java/org/telegram/custom/hooks/CustomHooks.java`
- `TMessagesProj/src/main/java/org/telegram/custom/utils/CustomLogger.java`

---

## 3. All 23 Upstream Pointer Hooks (Re-Apply in New Fork)

When you fork a newer version of Telegram, apply **ONLY** these exact `// CUSTOM_HOOK_START` ... `// CUSTOM_HOOK_END` blocks across **11 upstream files**. Notice: line numbers shift slightly in newer Telegram releases, so match by **Class + Method + Anchor Code**.

### 1) `TMessagesProj/src/main/java/org/telegram/messenger/BuildVars.java` (1 hook — optional/CI keys)
- **Anchor:** `APP_ID` / `APP_HASH` fields near top of `BuildVars`:
```java
    // CUSTOM_HOOK_START
    public static int APP_ID = BuildConfig.APP_ID;
    public static String APP_HASH = BuildConfig.APP_HASH;
    // CUSTOM_HOOK_END
```

### 2) `TMessagesProj/src/main/java/org/telegram/ui/SettingsActivity.java` (2 hooks)
- **Hook A — `fillItems(ArrayList<UItem> items, UniversalAdapter adapter)`** right after the Language item (`R.drawable.settings_language`):
```java
        // CUSTOM_HOOK_START
        org.telegram.custom.aicall.AiCallHooks.onSettingsFillItems(items);
        // CUSTOM_HOOK_END
```
- **Hook B — `onClick(UItem item, ...)`** right before `switch (item.id)`:
```java
        // CUSTOM_HOOK_START
        if (org.telegram.custom.aicall.AiCallHooks.onSettingsItemClick(this, item)) return;
        // CUSTOM_HOOK_END
```

### 3) `TMessagesProj/src/main/java/org/telegram/messenger/voip/VoIPPreNotificationService.java` (2 hooks)
- **Hook A — `show(...)`** right after `startRinging(context, account, user_id);`:
```java
            // CUSTOM_HOOK_START
            org.telegram.custom.aicall.AiCallHooks.onPreNotificationShow(context, account, user_id, call.id, video);
            // CUSTOM_HOOK_END
```
- **Hook B — `dismiss(..., boolean answered)`** right after `stopRinging();`:
```java
        // CUSTOM_HOOK_START
        org.telegram.custom.aicall.AiCallHooks.onPreNotificationDismiss(answered);
        // CUSTOM_HOOK_END
```

### 4) `TMessagesProj/src/main/java/org/telegram/messenger/voip/VoIPService.java` (7 hooks)
- **Hook G — `showIncomingNotification(...)`** right before `builder.setPriority(Notification.PRIORITY_MAX);`:
```java
		// CUSTOM_HOOK_START
		org.telegram.custom.aicall.AiCallHooks.onBuildIncomingNotification(this, builder);
		// CUSTOM_HOOK_END
```
- **Hook A — `startOutgoingCall()`** at top of method:
```java
		// CUSTOM_HOOK_START
		org.telegram.custom.aicall.AiCallHooks.onVoipStartOutgoingCall(this);
		// CUSTOM_HOOK_END
```
- **Hook B — `showNotification()`** right before `builder.setPriority(Notification.PRIORITY_MAX);`:
```java
			// CUSTOM_HOOK_START
			org.telegram.custom.aicall.AiCallHooks.onBuildCallNotification(this, builder);
			// CUSTOM_HOOK_END
```
- **Hook C — `onDestroy()`** at top of method:
```java
		// CUSTOM_HOOK_START
		org.telegram.custom.aicall.AiCallHooks.onVoipDestroy(this);
		// CUSTOM_HOOK_END
```
- **Hook D — `acceptIncomingCall()`** at top of method:
```java
		// CUSTOM_HOOK_START
		org.telegram.custom.aicall.AiCallHooks.onVoipAcceptIncomingCall(this);
		// CUSTOM_HOOK_END
```
- **Hook E — `startRinging()`** right after `dispatchStateChanged(STATE_WAITING_INCOMING);`:
```java
		// CUSTOM_HOOK_START
		org.telegram.custom.aicall.AiCallHooks.onVoipStartRinging(this);
		// CUSTOM_HOOK_END
```
- **Hook F — helper method** placed right before `onTgVoipPreStop()`:
```java
	// CUSTOM_HOOK_START
	public void refreshCustomNotification() { showNotification(); }
	// CUSTOM_HOOK_END
```

### 5) `TMessagesProj/src/main/java/org/telegram/messenger/voip/VoIPActionsReceiver.java` (1 hook)
- **`onReceive(Context context, Intent intent)`** at top of method:
```java
		// CUSTOM_HOOK_START
		if (org.telegram.custom.aicall.AiCallHooks.onNotificationAction(context, intent)) return;
		// CUSTOM_HOOK_END
```

### 6) `TMessagesProj/src/main/java/org/webrtc/voiceengine/WebRtcAudioManager.java` (1 hook)
- **`isLowLatencyInputSupported()`** at top of method (forces Java AudioRecord/AudioTrack path when AI call engine is active):
```java
    // CUSTOM_HOOK_START
    if (org.telegram.custom.aicall.AiCallHooks.shouldForceJavaAudio()) return false;
    // CUSTOM_HOOK_END
```

### 7) `TMessagesProj/src/main/java/org/webrtc/voiceengine/WebRtcAudioTrack.java` (1 hook)
- **`AudioTrackThread.run()`** right after `nativeGetPlayoutData(...)` / `assertTrue(sizeInBytes <= byteBuffer.remaining());`:
```java
        // CUSTOM_HOOK_START
        org.telegram.custom.aicall.AiCallHooks.onWebRtcPlayout(byteBuffer, sizeInBytes, sampleRate, audioTrack.getChannelCount());
        // CUSTOM_HOOK_END
```

### 8) `TMessagesProj/src/main/java/org/webrtc/voiceengine/WebRtcAudioRecord.java` (1 hook)
- **`AudioRecordThread.run()`** immediately BEFORE `nativeDataIsRecorded(bytesRead, nativeAudioRecord);`:
```java
          // CUSTOM_HOOK_START
          org.telegram.custom.aicall.AiCallHooks.onWebRtcRecord(byteBuffer, bytesRead, audioRecord.getSampleRate(), audioRecord.getChannelCount());
          // CUSTOM_HOOK_END
```

### 9) `TMessagesProj/src/main/java/org/telegram/messenger/voip/VideoCapturerDevice.java` (1 hook)
- **`init(long ptr, String deviceName)`** inside `if (videoCapturer == null)` right BEFORE `videoCapturer = enumerator.createCapturer(cameraName, ...)`:
```java
                    // CUSTOM_HOOK_START
                    videoCapturer = org.telegram.custom.aicall.AiCallHooks.createAiVideoCapturerIfActive();
                    if (videoCapturer == null)
                    // CUSTOM_HOOK_END
```

### 10) `TMessagesProj/src/main/java/org/telegram/ui/VoIPFragment.java` (1 hook)
- **`show(...)`** right after `windowView.addView(view);`:
```java
        // CUSTOM_HOOK_START
        org.telegram.custom.aicall.AiCallHooks.onVoipFragmentAttached(activity, windowView, fragment.callingUserTextureView);
        // CUSTOM_HOOK_END
```

### 11) `TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java` (3 hooks)
- **Hook A — `onItemClick(final int id)`** at top of ActionBar menu click handler:
```java
                // CUSTOM_HOOK_START
                if (org.telegram.custom.aicall.AiCallHooks.onChatMenuItemClick(ChatActivity.this, currentUser, id)) return;
                // CUSTOM_HOOK_END
```
- **Hook B — `createView(Context context)`** after adding `headerItem` sub-items:
```java
        // CUSTOM_HOOK_START
        org.telegram.custom.aicall.AiCallHooks.onChatMenuCreated(dialog_id, getUserConfig().getClientUserId(), currentUser, menu, headerItem);
        // CUSTOM_HOOK_END
```
- **Hook C — `addMessagesInternal(...)`** inside message render loop to hide raw `#nc-call-r` Saved Messages backup lines:
```java
            // CUSTOM_HOOK_START
            if (org.telegram.custom.aicall.AiCallHooks.shouldHideSavedCallRecord(dialog_id, getUserConfig().getClientUserId(), obj)) continue;
            // CUSTOM_HOOK_END
```

### 12) `TMessagesProj/src/main/java/org/telegram/ui/ProfileActivity.java` (3 hooks)
- **Hook A — `ActionBarMenuOnItemClick.onItemClick(int id)`** right after `else if (id == call_item || id == video_call_item) { onCallClicked(...); }`:
```java
                // CUSTOM_HOOK_START
                } else if (org.telegram.custom.aicall.AiCallHooks.onProfileMenuItemClick(ProfileActivity.this, getMessagesController().getUser(userId), id)) {
                    return;
                // CUSTOM_HOOK_END
```
- **Hook B — `phoneRow` `ItemOptions` click menu** right after `VideoCallViaTelegram`:
```java
                    // CUSTOM_HOOK_START
                    org.telegram.custom.aicall.AiCallHooks.onProfilePhoneOptions(ProfileActivity.this, user, o);
                    // CUSTOM_HOOK_END
```
- **Hook C — `createActionBarMenu(...)`** at end of `if (userId != 0)` `otherItem` sub-items:
```java
                // CUSTOM_HOOK_START
                org.telegram.custom.aicall.AiCallHooks.onProfileMenuCreated(user, otherItem);
                // CUSTOM_HOOK_END
```

### 13) `TMessagesProj/src/main/AndroidManifest.xml` (2 manifest hooks + 5 widget XML files)
- Add battery optimization exemption permission right after `RECEIVE_BOOT_COMPLETED`:
```xml
    <!-- CUSTOM_HOOK_START -->
    <uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" />
    <!-- CUSTOM_HOOK_END -->
```
- Register `AiStatusWidgetProvider`, `AiQuickStatusActivity`, `KeepAliveWatchdogReceiver`, and `KeepAliveJobService` right after `ContactsWidgetService`:
```xml
        <!-- CUSTOM_HOOK_START -->
        <receiver android:name="org.telegram.custom.aicall.AiStatusWidgetProvider" android:exported="false">
            <meta-data android:name="android.appwidget.provider"
                android:resource="@xml/ai_status_widget_info" />
            <intent-filter>
                <action android:name="android.appwidget.action.APPWIDGET_UPDATE" />
                <action android:name="org.telegram.custom.aicall.WIDGET_CLEAR_BUSY" />
                <action android:name="org.telegram.custom.aicall.WIDGET_TOGGLE_AI" />
            </intent-filter>
        </receiver>
        <activity
            android:name="org.telegram.custom.aicall.AiQuickStatusActivity"
            android:theme="@android:style/Theme.Translucent.NoTitleBar"
            android:excludeFromRecents="true"
            android:exported="false" />
        <receiver
            android:name="org.telegram.custom.push.KeepAliveWatchdogReceiver"
            android:enabled="true"
            android:exported="false">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
                <action android:name="android.intent.action.LOCKED_BOOT_COMPLETED" />
                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
                <action android:name="android.intent.action.QUICKBOOT_POWERON" />
                <action android:name="org.telegram.custom.push.ACTION_KEEP_ALIVE_TICK" />
            </intent-filter>
        </receiver>
        <service
            android:name="org.telegram.custom.push.KeepAliveJobService"
            android:permission="android.permission.BIND_JOB_SERVICE"
            android:exported="false" />
        <!-- CUSTOM_HOOK_END -->
```
- Copy the widget resources (`res/layout/ai_status_widget.xml`, `res/xml/ai_status_widget_info.xml`, `res/drawable/ai_widget_bg.xml`, `ai_widget_btn_primary.xml`, `ai_widget_btn_secondary.xml`).

### 14) `TMessagesProj/src/main/java/org/telegram/messenger/NotificationsService.java` (4 hooks in 1 file)
- `onCreate()`: `org.telegram.custom.push.KeepAliveController.promoteToForeground(this);`
- `onStartCommand(...)`: `org.telegram.custom.push.KeepAliveController.promoteToForeground(this);`
- `onTaskRemoved(Intent rootIntent)`: `org.telegram.custom.push.KeepAliveController.onServiceTaskRemovedOrDestroyed(this);`
- `onDestroy()`: `org.telegram.custom.push.KeepAliveController.onServiceTaskRemovedOrDestroyed(this);`

### 15) `TMessagesProj/src/main/java/org/telegram/messenger/ApplicationLoader.java` (1 hook)
- Top of `startPushService()`:
```java
        // CUSTOM_HOOK_START
        if (org.telegram.custom.push.KeepAliveController.onStartPushService(applicationContext)) return;
        // CUSTOM_HOOK_END
```

### 16) `TMessagesProj/src/main/java/org/telegram/messenger/GcmPushListenerService.java` (2 hooks)
- `onMessageReceived(...)` before `PushListenerController.processRemoteMessage(...)`:
```java
        // CUSTOM_HOOK_START
        if (org.telegram.custom.push.CustomFcmRouter.onMessageReceived(this, data)) return;
        // CUSTOM_HOOK_END
```
- `onNewToken(...)` at top of method:
```java
        // CUSTOM_HOOK_START
        org.telegram.custom.push.CustomFcmRouter.onNewToken(token);
        // CUSTOM_HOOK_END
```

### 17) Package Name Configuration (`com.ranonex.chat`)
- `gradle.properties`: `APP_PACKAGE=com.ranonex.chat`
- `TMessagesProj_AppStandalone/build.gradle`: Comment `applicationIdSuffix ".web"` inside `buildTypes.debug` and `buildTypes.standalone` wrapped in `// CUSTOM_HOOK_START` / `// CUSTOM_HOOK_END`.
- Replace all `google-services.json` files (`TMessagesProj/`, `TMessagesProj_App/`, `TMessagesProj_AppStandalone/`) with Firebase config matching `com.ranonex.chat`.

---

## 4. Build & Fast GitHub Actions APK Workflow (5–6 Min Builds)

Why GitHub Actions can build in **5–6 minutes** instead of **50+ minutes**:
- Telegram's slowest build step is compiling native C++ WebRTC/FFmpeg/tdlib (`CMake` + `NDK`) into `.so` files (~40–45 min).
- Because we **never modify `jni/`**, we compile C++ **once**, cache `.native-cache/arm64-v8a/*.so` in GitHub Actions, and on every subsequent Java edit pass `-PusePrebuiltJni=true` so Gradle skips CMake completely!

### Required `TMessagesProj/build.gradle` additions
1. Verify dependency exists in `dependencies { ... }`:
   ```groovy
   implementation 'com.neovisionaries:nv-websocket-client:2.14'
   ```
2. Guard `externalNativeBuild` inside `android { ... }` and `defaultConfig { ... }`:
   ```groovy
   // Inside android { ... }
   if (!project.hasProperty("usePrebuiltJni")) {
       externalNativeBuild {
           cmake {
               path 'jni/CMakeLists.txt'
           }
       }
   } else {
       sourceSets {
           main {
               jniLibs.srcDirs += ['build/prebuiltJniLibs']
           }
       }
   }

   // Inside defaultConfig { ... }
   if (!project.hasProperty("usePrebuiltJni")) {
       externalNativeBuild {
           cmake {
               version '3.22.1'
               arguments '-DANDROID_STL=c++_static', '-DANDROID_PLATFORM=android-23'
               targets 'tmessages.49', 'twidget'
           }
       }
   }
   ```
   *(Update `'tmessages.49'` or `ndkVersion` / `compileSdk` only if the newer Telegram release upgraded them.)*

3. Copy `.github/workflows/build-apk.yml` from this repo so pushes automatically cache `SDK/NDK` + `.native-cache/arm64-v8a` and run:
   ```bash
   ./gradlew :TMessagesProj_AppStandalone:assembleAfatDebug \
     -PtargetAbi=arm64-v8a \
     -PusePrebuiltJni=true \
     --build-cache \
     --no-daemon
   ```

---

## 5. Step-by-Step Upgrade Checklist When Updating Telegram

1. Fork or pull the newer `DrKLO/Telegram` release into a clean branch (e.g. `feature/ai-auto-answer-v2`).
2. Copy the entire `TMessagesProj/src/main/java/org/telegram/custom/` folder into the new fork.
3. Copy `CUSTOM_HOOKS_REGISTRY.md`, `TELEGRAM_FORK_MIGRATION_GUIDE.md`, and `.github/workflows/build-apk.yml`.
4. Apply the `-PusePrebuiltJni` guards + `nv-websocket-client` dependency in `TMessagesProj/build.gradle`.
5. Insert the **23 `CUSTOM_HOOK_START/END` pointer blocks** listed in Section 3 into the 11 upstream files (matching each method by name/anchor, not raw line numbers).
6. Verify all 23 pointers are present:
   ```powershell
   Select-String -Path (Get-ChildItem -Recurse -File "TMessagesProj/src/main/java" -Filter "*.java" | Where-Object { $_.FullName -notlike "*\custom\*" }).FullName -Pattern "CUSTOM_HOOK_START" | Measure-Object
   ```
   Confirm `Count` is `23` (or `22` if upstream handles `BuildVars` differently).
7. Push to GitHub (`git push origin <branch>`) and download the built APK from **GitHub Actions**!

---

## 6. Copy-Paste Prompt for Future AI Agents

> If you ask an AI coding agent in the future to port your code onto a new Telegram version, paste this:
>
> *"Read `TELEGRAM_FORK_MIGRATION_GUIDE.md` in full. Copy all files under `TMessagesProj/src/main/java/org/telegram/custom/` from our old fork into the new updated Telegram fork, apply the exact 23 `CUSTOM_HOOK_START/END` pointer hooks listed in Section 3 into the matching upstream methods, configure `TMessagesProj/build.gradle` with `-PusePrebuiltJni=true` and `.github/workflows/build-apk.yml`, verify hook count, and push to trigger the GitHub Actions APK build."*
