# Physical assignment isolation regression

- Date: 2026-12-08
- Source: 94ad9d44abcdbcfc557a918a26b9d82c6ceeab42 (assignment test and manifest)
- Build host: EliteBook G5, Android SDK 35
- Device: Samsung SM-A715F, USB ADB
- Package: org.sailinguk.racecam.telemetryregression
- APK: AssignmentRegression.apk, 12631 bytes, signature verified
- Dedicated test signer SHA-256: 953e743252bd23b174f0446034713d1725a22bb66a679af01fa42723edf26065
- Install: Success
- Instrumentation: AssignmentIsolationTest.testAssignmentIsolation
- Status code: 0; instrumentation result code: -1
- Output: OK (1 test)
- Test duration: 0.125 seconds; process exit 0

One composite test covers duplicate insertion, race/club/device isolation, cross-race insertion and acknowledgement rejection, database reopen persistence, and acknowledgement deletion. No live network, certificate enrollment, process death, or broker failover was tested. Existing production and demo packages were not replaced. Test uses a disposable database in the dedicated regression package.
