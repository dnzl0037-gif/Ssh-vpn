const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";
const VALID_HASH = "a".repeat(64);
const OTHER_HASH = "b".repeat(64);
const VALID_PAYLOAD = "U1ZQTgEBAAM0" + "A".repeat(80);

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validDoc(overrides = {}) {
  const now = new Date(Date.now() - 1000);
  return {
    ownerUid: ALICE_UID,
    label: "Edge SG Config",
    mode: "edge-ssh",
    displayCode: "K7M2P9 • 🔥🚀🛡⚡🌐🔑💎🛰",
    encryptedPayload: VALID_PAYLOAD,
    lockEnabled: true,
    lockedFields: ["SERVER_HOST_PORT", "CREDENTIALS"],
    passphraseProtected: false,
    schemaVersion: 1,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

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
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Unauthenticated user cannot read, list, or create cloud configs", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("cloud_configs").doc(VALID_HASH).get());
  await assertFails(unauthDb.collection("cloud_configs").get());
  await assertFails(unauthDb.collection("cloud_configs").doc(VALID_HASH).set(validDoc()));
});

test("Authenticated creator can create, get, update allowed fields, and delete own config", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(aliceDb.collection("cloud_configs").doc(VALID_HASH).set(validDoc()));
  await assertSucceeds(aliceDb.collection("cloud_configs").doc(VALID_HASH).get());
  await assertSucceeds(
    aliceDb.collection("cloud_configs").doc(VALID_HASH).update({
      label: "Renamed Config",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(aliceDb.collection("cloud_configs").doc(VALID_HASH).delete());
});

test("Other signed-in user can get by exact codeHash, cannot list/update/delete creator's config", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("cloud_configs").doc(VALID_HASH).set(validDoc());
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertSucceeds(bobDb.collection("cloud_configs").doc(VALID_HASH).get());
  await assertFails(bobDb.collection("cloud_configs").get());
  await assertFails(bobDb.collection("cloud_configs").where("ownerUid", "==", ALICE_UID).get());
  await assertFails(
    bobDb.collection("cloud_configs").doc(VALID_HASH).update({
      label: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(bobDb.collection("cloud_configs").doc(VALID_HASH).delete());
});

test("Creator list query scoped by ownerUid succeeds; unfiltered list fails", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("cloud_configs").doc(VALID_HASH).set(validDoc());
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(
    aliceDb.collection("cloud_configs").where("ownerUid", "==", ALICE_UID).get()
  );
  await assertFails(aliceDb.collection("cloud_configs").get());
});

test("Rejects invalid doc ID, spoofed ownerUid, extra fields, future timestamp, or @DocumentId id field", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection("cloud_configs").doc("short_id").set(validDoc()));
  await assertFails(aliceDb.collection("cloud_configs").doc(OTHER_HASH).set(validDoc({ ownerUid: BOB_UID })));
  await assertFails(aliceDb.collection("cloud_configs").doc(OTHER_HASH).set(validDoc({ extra: true })));
  await assertFails(aliceDb.collection("cloud_configs").doc(OTHER_HASH).set(validDoc({ id: OTHER_HASH })));
  await assertFails(
    aliceDb.collection("cloud_configs").doc(OTHER_HASH).set(
      validDoc({ createdAt: new Date(Date.now() + 60000), updatedAt: new Date(Date.now() + 60000) })
    )
  );
  await assertFails(aliceDb.collection("cloud_configs").doc(OTHER_HASH).set(validDoc({ lockedFields: ["A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M"] })));
});

test("Rejects immutable field mutation on update", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("cloud_configs").doc(VALID_HASH).set(validDoc());
  });
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(
    aliceDb.collection("cloud_configs").doc(VALID_HASH).update({
      displayCode: "AAAAAA • 🔥🔥🔥🔥🔥🔥🔥🔥",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("cloud_configs").doc(VALID_HASH).update({
      ownerUid: BOB_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("cloud_configs").doc(VALID_HASH).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});
