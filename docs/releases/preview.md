# Stashd Preview for Android

**Download the file ending in `.apk` from the assets below.** This early test build installs as **Stashd Preview** on Android 8 or newer. It uses a debug certificate and a separate package. Leave your existing Stashd installation in place. The two apps keep separate queues and history.

1. Tap **Files** for one or more files, or **Folder** for a directory including subfolders. Open the Android picker’s menu for connected providers such as Google Drive. Providers decide which files and folders are available.
2. Tap **Choose destination**. Select a separate writable folder on the phone.
3. Tap **Start download**. Notifications are optional. Use **Downloads** for progress and **History** to open or retry saved work.

This preview uses Android document access. It does not request Google OAuth or accept pasted Drive links. For the existing direct Drive build, see [Stashd rc.2](https://github.com/abhranilp1998/stasHD/releases/tag/v0.4.0-rc.2). Direct access remains subject to the Google project's account settings.

The app keeps source read permission for retries while its History records remain. Removing the last record releases source-only access. Completed copies stay in the destination. Some providers must restart interrupted files. Google-native document export and empty-folder copying are unavailable.

Report problems through [GitHub Issues](https://github.com/abhranilp1998/stasHD/issues). Include Android and app versions. Omit private file names, links, and account details.
