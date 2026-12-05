const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_vault_123";
const BOB_UID = "bob_vault_456";
const CHARLIE_UID = "charlie_intruder_789";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

const HASH_64 = "a".repeat(64);
const GENESIS_64 = "0".repeat(64);
const PUBKEY_SAMPLE = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE1234567890abcdef";
const FINGERPRINT_SAMPLE = "A1:B2:C3:D4:E5:F6:11:22:33:44:55:66";

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);

  await assertFails(unauthDb.collection("handles").doc("alice_ops").get());
  await assertFails(unauthDb.collection("conversations").where("memberUids", "array-contains", ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      handle: "alice_ops",
      displayName: "Alice",
      bio: "Zero PII",
      avatarIndex: 1,
      publicKeyBase64: PUBKEY_SAMPLE,
      keyFingerprint: FINGERPRINT_SAMPLE,
      defaultAutoDeleteSeconds: 30,
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("Zero-PII profile, handle uniqueness, and directory isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 2000);

  // Alice creates her private vault, handle index, and public zero-PII directory card
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      handle: "alice_ops",
      displayName: "Alice",
      bio: "Ephemeral relay",
      avatarIndex: 2,
      publicKeyBase64: PUBKEY_SAMPLE,
      keyFingerprint: FINGERPRINT_SAMPLE,
      defaultAutoDeleteSeconds: 30,
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection("handles").doc("alice_ops").set({
      handle: "alice_ops",
      userId: ALICE_UID,
      displayName: "Alice",
      publicKeyBase64: PUBKEY_SAMPLE,
      keyFingerprint: FINGERPRINT_SAMPLE,
      avatarIndex: 2,
      createdAt: past,
      updatedAt: past,
    })
  );

  await assertSucceeds(
    aliceDb.collection("directory").doc(ALICE_UID).set({
      userId: ALICE_UID,
      handle: "alice_ops",
      displayName: "Alice",
      bio: "Ephemeral relay",
      avatarIndex: 2,
      publicKeyBase64: PUBKEY_SAMPLE,
      keyFingerprint: FINGERPRINT_SAMPLE,
      createdAt: past,
      updatedAt: past,
    })
  );

  // Bob can look up Alice by exact handle or UID, but CANNOT list/scrape handles or directory, and CANNOT read Alice's private vault
  await assertSucceeds(bobDb.collection("handles").doc("alice_ops").get());
  await assertSucceeds(bobDb.collection("directory").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("handles").get());
  await assertFails(bobDb.collection("directory").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());

  // Bob cannot hijack Alice's handle
  await assertFails(
    bobDb.collection("handles").doc("alice_ops").update({
      displayName: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Conversations & E2EE messages enforce membership, sender-only permission toggle, and query alignment", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const past = new Date(Date.now() - 3000);

  await assertSucceeds(
    aliceDb.collection("conversations").doc("conv_1").set({
      title: "@bob_sec",
      groupChat: false,
      ownerId: ALICE_UID,
      memberUids: [ALICE_UID, BOB_UID],
      memberPublicKeys: [PUBKEY_SAMPLE, PUBKEY_SAMPLE],
      memberHandles: ["alice_ops", "bob_sec"],
      autoDeleteSeconds: 30,
      lastMessagePreview: "E2EE AES-256-GCM",
      lastTransportChannel: "CLOUD_E2EE",
      createdAt: past,
      updatedAt: past,
    })
  );

  // Filtered query succeeds for members; unfiltered fails
  await assertSucceeds(
    bobDb.collection("conversations").where("memberUids", "array-contains", BOB_UID).get()
  );
  await assertFails(bobDb.collection("conversations").get());
  await assertFails(
    charlieDb.collection("conversations").doc("conv_1").get()
  );

  // Alice sends an encrypted message with allowRecipientSave = false
  await assertSucceeds(
    aliceDb.collection("conversations").doc("conv_1").collection("messages").doc("msg_1").set({
      conversationId: "conv_1",
      senderId: ALICE_UID,
      senderHandle: "alice_ops",
      memberUids: [ALICE_UID, BOB_UID],
      ciphertext: "dGVzdF9jaXBoZXJ0ZXh0",
      iv: "MTIzNDU2Nzg5MDEy",
      messageType: "IMAGE",
      mediaMimeType: "image/jpeg",
      mediaFileName: "intel.jpg",
      mediaCiphertext: "ZW5jcnlwdGVkX2J5dGVz",
      mediaIv: "MTIzNDU2Nzg5MDEy",
      allowRecipientSave: false,
      autoDeleteSeconds: 30,
      expiresAtEpochMs: Date.now() + 30000,
      transportChannel: "BLE_MESH_CHAIN",
      ledgerHash: HASH_64,
      previousLedgerHash: GENESIS_64,
      blockIndex: 0,
      hopPath: ["node-a", "relay-b"],
      createdAt: past,
      updatedAt: past,
    })
  );

  // Bob can query messages when filtered by memberUids, cannot toggle allowRecipientSave (only sender can!)
  await assertSucceeds(
    bobDb.collection("conversations").doc("conv_1").collection("messages").where("memberUids", "array-contains", BOB_UID).get()
  );
  await assertFails(
    bobDb.collection("conversations").doc("conv_1").collection("messages").doc("msg_1").update({
      allowRecipientSave: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Alice (sender) can grant recipient save permission
  await assertSucceeds(
    aliceDb.collection("conversations").doc("conv_1").collection("messages").doc("msg_1").update({
      allowRecipientSave: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Charlie cannot read or delete the message
  await assertFails(
    charlieDb.collection("conversations").doc("conv_1").collection("messages").doc("msg_1").get()
  );
  await assertFails(
    charlieDb.collection("conversations").doc("conv_1").collection("messages").doc("msg_1").delete()
  );

  // Bob (member) can trigger self-destruct deletion
  await assertSucceeds(
    bobDb.collection("conversations").doc("conv_1").collection("messages").doc("msg_1").delete()
  );
});

test("Ledger blocks are immutable and Web Sessions are owner-isolated", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("ledger_blocks").doc("blk_0").set({
      blockIndex: 0,
      previousHash: GENESIS_64,
      txHash: HASH_64,
      merkleRoot: HASH_64,
      payloadSha256: HASH_64,
      senderFingerprint: FINGERPRINT_SAMPLE,
      conversationId: "conv_1",
      transportChannel: "SATELLITE_BURST",
      hopPath: ["node-a", "SAT-LEO-BURST"],
      allowRecipientSave: false,
      autoDeleteSeconds: 30,
      timestampMs: Date.now() - 2000,
      createdAt: past,
    })
  );

  // Ledger block cannot be tampered with / updated even by Alice
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("ledger_blocks").doc("blk_0").update({
      txHash: "b".repeat(64),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("ledger_blocks").get()
  );

  // Web session create & revoke
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("web_sessions").doc("sess_1").set({
      deviceLabel: "ElitesWeb Browser",
      pairingCode: "ELT-9X4M-7Q",
      sessionKeyDigest: "abcdef1234567890abcdef",
      sessionActive: true,
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("web_sessions").doc("sess_1").update({
      sessionActive: false,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("web_sessions").get()
  );
});
