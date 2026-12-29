# Native Home v1 foundation contract, wire candidate 1.0

This is the first executable native-only boundary after 1253, not an APK
for real migration. Basis: software81 InfoSET-Native-Home-v1.zip, SHA-256
90ca23a3cff3f65cea0d46b7c3a1d2ff284379718074615b8d9626ab0848bd2b.
See source-map-index.json and foundation-coverage.csv: all 389 migration rows,
721 declared fields and 600 feature IDs are tracked, no individual production
PASS is asserted. The separate old-app signed release remains untouched.

## Identities and profiles

- Home ID/lineage, scope/kind/id, revision, numeric sequence, authority epoch
  and source-independent root are different identities; all remain text except
  bounded canonical decimal counters. No UUID regeneration for existing
  object IDs, no same-name model merging, no source/path lookup for native reads.
- FULL is self-contained and can initialize an empty independent native
  instance, or a verified same-lineage successor after CAS against active root.
  It is the only active profile supported by this foundation.
- MOVE requires non-null authenticated input proof (all audited M items,
  closed global writer fence, exact source/destination binding, ordinary
  transformation proof, all sealed groups independently verifiable, zero
  blockers), with the same record/partition grammar. No live MOVE entry or
  successful MOVE archive is allowed until old-side projections, no-network
  converter, authentic same-signature distinct-UID receiver and proof verifier
  actually exist. Existing OLD-*-DRAFT-1 and preparation packs never activate.
- SCOPE is explicitly selected realm/domain export or exchange; must carry
  declared scope, dependency and authority closure, conflicts and scope-specific
  receipt. It cannot enter whole-home activation. This foundation rejects
  SCOPE read and write; its eventual minor/required-feature revision must
  freeze those added fields. No fake scope or empty partition is accepted.
- Unknown major/minor/required feature, unknown record/type/schema, missing or
  unknown required data and nonempty ext (until same-realm extension
  preservation has independent tests) fail closed. Complete native HOME is
  not yet implemented for every type.

## Exact wire bytes, testable here

- STORE ZIP, deterministic order format.json, manifest.bin, then
  s/00000001.bin ... generated slots; no original names or paths. Each entry
  nonempty, no directories, method STORE, fixed DOS local time
  2000-01-01T00:00:00, canonical version/CRC/size fields from Java ZIP writer,
  no comments, extras, trailing data or alternate metadata. Decoder cross
  checks central and local order/size/CRC then reconstructs canonical ZIP to
  SHA-256; no extraction. Canonical JDK/Android equality and future cross
  platform exact bytes must be tested (cannot claim Mac support now).
- Public header canonical JSON exact fields format=infoset.home, major 1,
  minor 0, archiveId canonical UUID, suite AES256_GCM_FRAME_V1,
  manifestKeyWrap canonical padded standard base64. This suite is deliberately
  not secretstream and never falls back. JCA standard AES-GCM/HKDF uses
  reviewed primitives; see crypto-foundation.md for exact frame bytes and
  independently generated golden vector. Final suite selection, libsodium
  alternative, hardware custody and independent crypto review remain gates.
- Directory recovery secret = independent high entropy 32 bytes. Generate
  random 32-byte manifest key, wrap to directory secret using frame codec
  and AAD canonical JSON array ["infoset.home/1",archiveId,"manifest-key-wrap","",""].
  Manifest encryption AAD = entire canonical public header bytes.
- Every realm has its own independent high entropy 32-byte recovery secret.
  All provided recovery keys including directory key must be distinct. Fresh
  32-byte partition data key encrypted for that realm's secret only;
  directory key cannot decrypt any realm data key. Opaque handle =
  hex HMAC-SHA256(realmRecoveryKey,
  canonical JSON array ["infoset.home/1",archiveId,"recovery-handle",realm,""]).
  Sorted ASCII handles assign numbered slots. No opaque handle is cross-archive
  stable. The encrypted total manifest conforms to manifest.schema.json with
  explicit keyWrap per partition; no real realm name or private logical root
  in total manifest. AAD for key wrap = canonical JSON array with purpose
  "partition-key-wrap", handle, slot. AAD for partition body same with
  purpose "partition". Manifest and body authentication, length and digest
  both mandatory.
- Decrypted partition is u32-BE header length then canonical UTF-8 partition
  header then framed record stream, exact EOF; metadata has homeId/archiveId/
  generation, realm, handle, policy revision, domain/version/classification
  counts, stream hash, logical root. All recomputed, not trusted as claims.
  Foundation authority identifier is the realm; per-record actor/owner,
  recipient, grant and revocation are additional mandatory policy checks.
  Record stream u32-BE count, then repeatedly u32-BE length + canonical JSON
  bytes. The wire frame contains exactly {"realm":...,"record":{...}}; inner
  record conforms to record.schema.json, requiring domain/type/schema/key/
  revision/seq/op/data/ext. The wrapper binds every record to its realm.
  Record sort realm/domain/type/scope/kind/id by unsigned UTF-8 bytes then
  numeric seq and revision; canonical control JSON keys ordered UTF-16.
  Strict UTF-8, RFC 8785 restricted integer-only canonical JSON, no
  non-finite/floating JSON numbers; precise decimals use strings; no Unicode
  normalization, duplicate keys or noncanonical encoding accepted. Test
  gold/record-v1.* independently obtained via Python canonical restricted
  subset, and crypto gold independently via OpenSSL-backed Python AESGCM/HKDF.
- Realm root = SHA-256 ASCII "InfoSET/realm-root/1\0" followed by each
  ordered record's u32-BE length and record bytes. Home logical root = SHA-256
  canonical JSON {"format":"infoset.home.logical-root/1","homeId":...,
  "lineage":...,"authorityEpoch":"...","realms":{realm:realmRoot,...}}.
  Logical root excludes archive ID/ciphertext/clock/generation; only computed
  inside complete authorized session. Root is not in public or archive total
  manifest. Metadata, counts, history and object identity are independently
  verified. Future assets must join same root contract before enabling them.
- Foundation budgets: 32 realm keys, 100,000 records, 4 MiB single record
  or control header, 16 MiB whole plaintext partition, 96 MiB whole ZIP,
  depth 64. Exact bounds checked before allocation. No streaming large file
  production promise; assets, extension streams, paging, resumable
  export and SAF/non-atomic destination remain explicit blockers. No passwords,
  no shared cross-actor recovery secret, no device credential copied.

## Implemented native domain subset (not entire 389-item mapping)

Strict shared HomeDomainRules used by wire and local store, with only these
pairs: MAIL/Letter (explicit recipient, seal time and separate open mutation),
DOC/Document (immutable version chain, exact Unicode and CRLF), READ/Mark
(exact document scope/id/revision, UTF-16 span and anchor checked against
pinned body), MEM/Evidence (owner, deletion tombstone no body),
MODEL/ProviderCatalog (minimal provider-scoped model entry, same names
preserved), COST/UsageFact (unknown null distinct from exact zero and priced
decimal string), RUN/FrozenHistory (HISTORY-only receipt, no executor),
IAM/GrantDecision (explicit owner/viewer/target/expiry, revoke wins).
Multiple revisions, tombstone, wrong realm, unknown required type and
cross-realm implicit grant rejected. Mark visibility requires body access.
Full actor authentication and policy granularity beyond subset remain pending;
caller actor strings are trusted only in the synthetic entry, not production
authentication. No UI can unlock another actor with the directory key.

Local store privately encrypts every realm, independent key; authenticated
active pointer and index, real fsync, verify staged ciphertext and full domain
root before pointer CAS rename. Temp or staged failure leaves old active
root; retains predecessor encrypted, no automatic fallback/resurrection.
Publication of FULL ZIP uses a fully readback-verified, fsynced staging file
and same-directory atomic rename under a persistent process and filesystem lock.
The Android emulator denied hard links, so the app-private cooperative directory
has an explicit destination-absent check under lock immediately before rename;
there is no copy/non-atomic fallback. Every native publisher shares the same
lock inode; an existing archive is rejected and never replaced by another
cooperating publisher. This is deliberately NOT a guarantee against arbitrary
non-cooperative processes in shared/untrusted directories, nor a SAF writer.
A failure after publication may be commit-uncertain, must re-verify the
completed file; actual SAF provider needs separate commit receipt.
No hardware rollback guarantee, physical erasure, power-cut or live remote
writer proof. Full restoration only accepts verified decoded native records
and requires all independent authorized realm keys.

## Evidence and remaining gates

Standalone Android debug-only com.infoset.home uses no legacy dependency,
network permission or background worker. Native service A creates synthetic
records, exports FULL; a clean B with independent local keys recovers using
separate recovery keys; wrong recovery fails B stays empty. B opens the
letter only after authorized explicit action, writes third revision, revokes
grant and purges evidence; B exports again and clean C restores, proves exact
original mark/version, permissions, no resurrection, same-name model IDs,
unknown cost and historical receipt. The core is also exercised by JVM tests
with direct crypto and independent archive gold. No actual user content,
model calls, import adapter, release or old-app modification.

Real MOVE, scoped SCOPE, recipient pairing, authority-specific hardware
key storage/recovery and real user consent, authenticated old input and
full 389/721/600 mapping, cross-domain reference/asset graph, actual global
freeze, old external unique originals, all existing feature UI/tool parity,
big archive/disk/interrupt/physical-device and independent Mac read/write,
strict 3039 acceptance receipts are not done. The proof is not a full migration.
