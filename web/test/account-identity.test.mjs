import test from "node:test";
import assert from "node:assert/strict";
import { accountName, accountLogin, signInProblem } from "../src/account-identity.mjs";

test("identity prefers the display name and keeps the login available", () => {
  const user = { displayName: " Vito ", username: "vito", email: "vito@example.org" };
  assert.equal(accountName(user), "Vito");
  assert.equal(accountLogin(user), "vito");
});

test("blank names fall back to username or email and never an opaque identity", () => {
  assert.equal(accountName({ displayName: " \t", username: " vito " }), "vito");
  assert.equal(accountName({ displayName: "", username: " ", email: "vito@example.org" }), "vito@example.org");
  assert.equal(accountName({ subject: "00000000-0000-4000-8000-000000000001" }), null);
  assert.equal(accountName(null), null);
  assert.equal(accountLogin({ displayName: "Vito" }), null);
});

test("a failed single sign-on is explained only by the server's own codes", () => {
  assert.equal(signInProblem("https://usuals.example.org/?signin=cancelled"), "signInCancelled");
  assert.equal(signInProblem("https://usuals.example.org/?signin=invitation_required&view=list"), "invitation_required");
  for (const query of ["", "?signin=", "?signin=toString", "?signin=Call+this+number"])
    assert.equal(signInProblem("https://usuals.example.org/" + query), null);
});
