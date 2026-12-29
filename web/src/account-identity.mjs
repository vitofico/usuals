const present = (value) => typeof value === "string" && value.trim() || null;

/** Only human-readable identity fields belong in account labels. */
export const accountName = (user) =>
  present(user?.displayName) || present(user?.username) || present(user?.email);

export const accountLogin = (user) => present(user?.username) || present(user?.email);

const signInProblems = {
  cancelled: "signInCancelled", expired: "signInExpired", unavailable: "signInUnavailable", forbidden: "forbidden",
  invitation_required: "invitation_required", email_verification_required: "email_verification_required", reauthentication_required: "reauthentication_required",
};
/** The text explaining why single sign-on came back without signing in, or null. Only the server's own codes count. */
export const signInProblem = (href) => {
  const code = new URL(href).searchParams.get("signin");
  return Object.hasOwn(signInProblems, code) ? signInProblems[code] : null;
};
