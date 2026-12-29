# Native home proof entry

This isolated Android module builds only the debug variant with application ID
`com.infoset.home`. It is **not** a production APK, a receiving service,
a converter, or a release-signing implementation. It depends on
`:native-home-core`, not on the old app or adapters. No Internet permission,
background work component, incoming data intent or external-storage access
is provided.

Launch the activity, press "运行原生写入与两次恢复". The displayed result is
derived from genuine native service assertions in FoundationJourney: independently
keyed blank A/B/C, independent recovery material, full backup A, reject wrong
recovery while B stays empty, restore B, explicitly open timed synthetic mail,
write third document revision, preserve exact old annotation, purge evidence and
revoke access, full backup B, restore C and re-check the record semantics. Every
run uses newly generated memory-only keys, random app-private synthetic paths and
deletes only that run directory after completion. The entry never displays any
key, plaintext exception or internal file path.

CI must build app and app-test, install both on a disposable emulator, launch the
actual activity and run `com.infoset.home.FoundationEntryTest`. The instrumentation
calls the visible entry, not an alternative service endpoint, waits for the outcome
and asserts no Internet permission or background service/receiver. It writes the
actual final entry screenshot to `cache/native-home-foundation-entry.png` for
collection by the strict workflow.

Not established by this entry: physical handset behavior, production signing,
actual Android Keystore, actor authentication, secure key-entry UI, SAF selection
and retention, Mac interoperability, MOVE pairing and converter, old-user
data import, full domain/UI/tool coverage, production release. The synthetic
private material is deliberately screen-safe; don't remove screenshot protection
from actual private-content screens.
