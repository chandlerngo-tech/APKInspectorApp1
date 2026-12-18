Project Title: APK Inspector

Team member names: Chandler Ngo

Project description: Android APK extraction and analysis application built with Kotlin and Jetpack Compose. It opens any installed app, or an APK file picked from storage, and inspects it from the manifest down to individual DEX bytecode instructions and ARM64 machine code.

Problem the application solves: Extracting and understanding APK data from any application through an app in an organized, simple manner, while keeping what an APK can do (static analysis) separate from what it was actually seen doing on the device (runtime evidence)

Main features:
- Application browser, search, and APK import from storage
- APK details, Extract APK to downloads (split APKs as a zip), and F-Droid catalog lookup
- Manifest and permissions: protection levels, granted permissions, exported components, and the decoded AndroidManifest.xml
- DEX explorer: packages, classes, strings, smali, method bytecode, callers and callees
- Native libraries: ELF header and symbols, JNI links to Java native methods, and ARM64 disassembly
- APK File Structure View with text, decoded XML, and hex viewers
- Capabilities and runtime: static capabilities (permissions + API calls in code) shown separately from runtime usage, storage, and network statistics, with Perfetto instructions for hardware tracing
- Analysis History saved on the device (Room) and in the cloud (Firebase), plus analyst notes (Retrofit)

Technologies used: Kotlin, Jetpack Compose, Material 3, Navigation Compose, ViewModel and StateFlow, Coroutines, Room, Retrofit with Gson, Firebase Authentication and Cloud Firestore, dexlib2 and baksmali, Android PackageManager, Storage Access Framework, UsageStatsManager, StorageStatsManager, NetworkStatsManager, Github, Android Studio

Architecture overview (MVVM):
UI:
- AppListScreen.kt
- ApkDetailsScreen.kt
- ManifestScreen.kt
- DexScreens.kt
- NativeScreens.kt
- ArchiveScreen.kt
- RuntimeScreen.kt
- HistoryScreen.kt
- NotesScreen.kt
- Common.kt
- AppNavigation.kt

ViewModel:
- AppListViewModel.kt
- ApkDetailsViewModel.kt
- ManifestViewModel.kt
- DexViewModels.kt
- NativeViewModels.kt
- ArchiveViewModels.kt
- RuntimeViewModel.kt
- HistoryViewModel.kt
- NotesViewModel.kt

Data:
- InstalledAppRepository.kt
- ApkAnalyzer.kt
- ApkExporter.kt
- ApkWorkspace.kt
- manifest/BinaryXmlDecoder.kt, ManifestAnalyzer.kt
- dex/DexIndex.kt, MethodDetail.kt, XrefIndex.kt, SmaliRenderer.kt
- nativelib/ElfParser.kt, JniNames.kt, Arm64Disassembler.kt
- CapabilityAnalyzer.kt
- RuntimeRepository.kt
- LocalHistoryRepository.kt, local/AppDatabase.kt, AnalysisDao.kt, AnalysisEntity.kt
- FDroidRepository.kt, NotesRepository.kt, remote/RetrofitInstance.kt
- AuthRepository.kt, AnalysisHistoryRepository.kt

Model:
- InstalledApp.kt
- ApkFileEntry.kt
- ApkSource.kt
- LoadedApk.kt
- ApkSummary.kt
- ManifestReport.kt
- AnalysisRecord.kt
- Note.kt
- AuthUser.kt

Dependency injection:
- AppContainer.kt (created once in ApkInspectorApplication.kt)

Screenshots of all major screens:

Application Browser:

<img width="374" height="836" alt="image" src="https://github.com/user-attachments/assets/f25f7965-155f-4ec0-b49c-f8138ca82651" />



APK File Structure and Extract Option:

<img width="363" height="831" alt="image" src="https://github.com/user-attachments/assets/64b8d36e-da7d-4e68-9677-2f41b751224e" />



Analysis History:

<img width="374" height="848" alt="image" src="https://github.com/user-attachments/assets/011dadba-eb81-480f-9621-f30b24ef445d" />



DEX Explorer:

<img width="371" height="846" alt="image" src="https://github.com/user-attachments/assets/996369e1-528d-444a-962f-25c614444926" />



Capabilities and Runtime:

<img width="369" height="844" alt="image" src="https://github.com/user-attachments/assets/01fb844a-0e73-443e-b61d-b4db6a9ec5c3" />



Code Analysis Example:

<img width="372" height="856" alt="image" src="https://github.com/user-attachments/assets/d5df977c-6f6d-4fa6-8d9a-d4950c570c61" />



Installation/run instructions:
Requirements
- Android Studio
- Android SDK
- Git
- Android emulator or physical Android device running Android 8.0 (API 26) or newer

Steps
1. Clone the GitHub repository:
- git clone https://github.com/chandlerngo-tech/APKInspectorApp1.git
2. Open Android Studio.
3. Select Open and choose the cloned APKInspectorApp1 folder.
4. Allow Gradle to synchronize and install any missing Android SDK dependencies.
5. Start an Android emulator or connect a physical Android device with USB debugging enabled.
6. Click Run in Android Studio.
7. Once APK Inspector launches, select an installed application, or press Import APK file, to inspect its APK contents.
8. Press Extract APK to choose a destination and export the APK file.

Optional setup:
- Cloud history (Firebase): create a Firebase project, add an Android app with package name com.example.apkinspector, place google-services.json in the app/ folder, enable Email/Password sign-in, create a Cloud Firestore database with the rules in firestore.rules, and rebuild.
- Analyst notes: run the local notes server with npx json-server@0.17.4 --watch notes-server/db.json --port 3000 --host 0.0.0.0 (see notes-server/README.md).
- Runtime evidence: on the Capabilities and runtime screen, press Open Usage access settings and allow APK Inspector.
- Hardware tracing (from a computer): adb shell perfetto -o /data/misc/perfetto-traces/trace.pftrace -t 20s sched freq idle am wm gfx view binder_driver hal camera, then adb pull /data/misc/perfetto-traces/trace.pftrace and open it at https://ui.perfetto.dev

Course concepts used:
- Kotlin Basics / Advanced: data classes, sealed interfaces, object singletons, extension functions, lambdas, when expressions
- Jetpack Compose State: remember, rememberSaveable, state hoisting (Route and Screen), LazyColumn, LaunchedEffect, BackHandler
- Navigation Part 1 and 2: NavHost with 14 routes, route arguments, SavedStateHandle, popBackStack
- Data Persistence: Room entity, DAO with Flow queries, Upsert, and database
- Advanced State Management and Architecture: one UiState per screen, StateFlow, combine and stateIn, repository interfaces, ViewModel factories
- Coroutines and Retrofit: suspend functions, Dispatchers.IO and Default, viewModelScope, Retrofit GET for F-Droid
- Retrofit CRUD: notes with POST, GET, PUT, PATCH, and DELETE
- Firebase Integration: Firebase Authentication and Cloud Firestore with live updates

Tests:
- Run ./gradlew testDebugUnitTest
- Arm64DisassemblerTest, JniNamesTest, EdgeListTest, FormattingTest, and AppListViewModelTest (fake repository with coroutines-test)

Limitations:
- Everything except the runtime section is static analysis: it shows what is in the APK, not what actually runs
- The ARM64 disassembler covers common integer instructions; others are shown as .inst
- Runtime evidence is limited to what Android records (usage time, storage, network bytes)

Team member contributions:
Chandler Ngo responsible for all Android Studio programming and project work done using Kotlin and Jetpack Compose
