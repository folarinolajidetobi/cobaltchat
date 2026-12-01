const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_123";
const BOB_UID = "bob_uid_456";
const CHARLIE_UID = "charlie_uid_789";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

test("Unauthenticated requests are denied across all collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").where("discoverable", "==", true).get());
  await assertFails(unauthDb.collection("chats").where("memberUids", "array-contains", ALICE_UID).get());
  await assertFails(unauthDb.collection("calls").where("memberUids", "array-contains", ALICE_UID).get());
});

test("User public profile and private PII isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      handle: "@alice",
      bio: "Hello",
      statusEmoji: "🌊",
      statusText: "Available",
      presence: "online",
      publicKeyB64: "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtest",
      discoverable: true,
      lastSeenAt: now,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Private PII doc
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("private").doc("account").set({
      userId: ALICE_UID,
      email: "alice@example.com",
      biometricLockEnabled: true,
      themeMode: "dark",
      bubbleStyle: "cobalt",
      notificationsEnabled: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Bob can read Alice's public profile & query discoverable users
  await assertSucceeds(bobDb.collection("users").doc(ALICE_UID).get());
  await assertSucceeds(bobDb.collection("users").where("discoverable", "==", true).get());

  // Bob CANNOT read Alice's private PII or modify Alice's public profile
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("private").doc("account").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({ displayName: "Hacked", updatedAt: new Date(Date.now() - 1000) })
  );
  // Unfiltered users list fails
  await assertFails(bobDb.collection("users").get());
});

test("Chat thread, E2EE message, read receipt, and chunk isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 5000);

  const chatPayload = {
    type: "group",
    title: "Ocean Team",
    memberUids: [ALICE_UID, BOB_UID],
    adminUids: [ALICE_UID],
    wrappedKeys: { [ALICE_UID]: "wrapA", [BOB_UID]: "wrapB" },
    attachedBotIds: [],
    lastMessagePreview: "encrypted",
    lastMessageIv: "iv123",
    lastMessageSenderId: ALICE_UID,
    lastMessageAt: now,
    typingBy: {},
    readTimestamps: { [ALICE_UID]: now },
    createdBy: ALICE_UID,
    createdAt: now,
    updatedAt: now,
  };

  await assertSucceeds(aliceDb.collection("chats").doc("chat_1").set(chatPayload));

  // Member queries with array-contains succeed; unfiltered list fails
  await assertSucceeds(bobDb.collection("chats").where("memberUids", "array-contains", BOB_UID).get());
  await assertFails(bobDb.collection("chats").get());
  // Non-member Charlie cannot read chat_1
  await assertFails(charlieDb.collection("chats").doc("chat_1").get());

  // Send E2EE message
  await assertSucceeds(
    aliceDb.collection("chats").doc("chat_1").collection("messages").doc("msg_1").set({
      chatId: "chat_1",
      memberUids: [ALICE_UID, BOB_UID],
      senderId: ALICE_UID,
      senderName: "Alice",
      kind: "voice",
      ciphertextB64: "ZW5jcnlwdGVk",
      ivB64: "aXYxMjM=",
      keyVersion: 1,
      voiceDurationMs: 4200,
      waveformSamples: [10, 40, 80, 30],
      chunkCount: 1,
      status: "sent",
      readByUids: [ALICE_UID],
      createdAt: now,
      updatedAt: now,
    })
  );

  // Encrypted chunk
  await assertSucceeds(
    aliceDb.collection("chats").doc("chat_1").collection("messages").doc("msg_1").collection("chunks").doc("0").set({
      chatId: "chat_1",
      messageId: "msg_1",
      senderId: ALICE_UID,
      memberUids: [ALICE_UID, BOB_UID],
      index: 0,
      ciphertextB64: "Y2h1bmsw",
      ivB64: "aXYw",
      createdAt: now,
    })
  );

  // Bob marks message read
  await assertSucceeds(
    bobDb.collection("chats").doc("chat_1").collection("messages").doc("msg_1").update({
      status: "read",
      readByUids: [ALICE_UID, BOB_UID],
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Bob cannot tamper with message ciphertext
  await assertFails(
    bobDb.collection("chats").doc("chat_1").collection("messages").doc("msg_1").update({
      ciphertextB64: "tampered",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Charlie cannot read Alice/Bob messages or chunks
  await assertFails(
    charlieDb.collection("chats").doc("chat_1").collection("messages").doc("msg_1").get()
  );
  await assertFails(
    charlieDb.collection("chats").doc("chat_1").collection("messages").get()
  );
  const charlieSnap = await assertSucceeds(
    charlieDb.collection("chats").doc("chat_1").collection("messages").where("memberUids", "array-contains", CHARLIE_UID).get()
  );
  if (charlieSnap.size !== 0) {
    throw new Error("Expected 0 messages for non-member");
  }
  await assertFails(
    charlieDb.collection("chats").doc("chat_1").collection("messages").doc("msg_1").collection("chunks").doc("0").get()
  );
});

test("Voice call signaling terminal state lock and bots isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("calls").doc("call_1").set({
      callerId: ALICE_UID,
      calleeId: BOB_UID,
      memberUids: [ALICE_UID, BOB_UID],
      callerName: "Alice",
      calleeName: "Bob",
      status: "ringing",
      callerPublicKeyB64: "pubA",
      sdpOffer: "v=0...",
      durationSec: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    bobDb.collection("calls").doc("call_1").update({
      status: "connected",
      calleePublicKeyB64: "pubB",
      sdpAnswer: "v=0ans...",
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  await assertSucceeds(
    aliceDb.collection("calls").doc("call_1").update({
      status: "ended",
      durationSec: 42,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Terminal state lock prevents modifying ended call
  await assertFails(
    bobDb.collection("calls").doc("call_1").update({
      status: "connected",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bot isolation
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("bots").doc("bot_1").set({
      userId: ALICE_UID,
      name: "DeployBot",
      handle: "@deploy_bot",
      description: "Triggers CI webhooks",
      avatarColorHex: "#0066CC",
      triggerMode: "both",
      webhookUrl: "https://example.com/hook",
      hasSigningSecret: true,
      commands: ["/deploy", "/status"],
      lastStatusCode: 0,
      lastLatencyMs: 0,
      lastResponsePreview: "",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("bots").get());
  await assertFails(charlieDb.collection("users").doc(ALICE_UID).collection("bots").get());
});
