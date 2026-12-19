// Small helpers the views' hyperscript calls. They live here, not in a hyperscript `js` block, because the
// Content-Security-Policy forbids eval, and a `js` block is eval.

/** Keeps only the digits of a pasted or typed code, at most [max] of them. */
function gorefestDigitsOnly(input, max) {
  input.value = input.value.replace(/\D/g, "").slice(0, max);
}

/** The invite preview's date, "Saturday 14 March", from a date field's value (yyyy-mm-dd). Noon, so no time zone shifts the day. */
function gorefestPreviewDate(d) {
  return new Date(d + "T12:00:00").toLocaleDateString("en-GB", { weekday: "long", day: "numeric", month: "long" });
}

/**
 * Updates the play log's summary card, its dock label and its warning as choices change, in the browser: no round trip.
 * The warnings' wording comes from the form's data-just-you and data-too-few ({game}, {min}), so it lives on the server.
 */
function gorefestLogSummary(form) {
  const g = form.querySelector("input[name=game]:checked");
  const name = g ? g.closest("label").querySelector(".gf-tile__name").textContent : "";
  const ticked = form.querySelectorAll("input[name=players]:checked").length;
  const guests = parseInt((form.querySelector("input[name=guests]:checked") || {}).value || "0", 10);
  const n = ticked + guests;
  const d = (form.querySelector("input[name=duration]:checked") || {}).value || "";
  const m = /^(\d+)(m|h)(\+)?$/.exec(d);
  const time = !m ? "no time chosen" : m[2] === "h" ? (m[3] ? m[1] + " h or more" : "about " + m[1] + " h") : "about " + m[1] + " min";
  const who = n + (n === 1 ? " player" : " players");
  const alone = ticked === 1 && guests === 0 && form.querySelectorAll("input[name=players]").length > 1;
  const min = g ? parseInt(g.dataset.minPlayers || "1", 10) : 1;
  const check = name && n < min
    ? form.dataset.tooFew.replace("{game}", name).replace("{min}", String(min))
    : alone ? form.dataset.justYou : "";
  const say = function (key, text) {
    document.querySelectorAll("[data-log=" + key + "]").forEach(function (el) { el.textContent = text; });
  };
  say("game", name || "Pick a game");
  say("about", who + " · " + time);
  say("dock", name ? (alone ? "Just you? " : "") + "Log " + name + " · " + who + " · " + d : "Log it");
  document.querySelectorAll("[data-log=check]").forEach(function (el) { el.textContent = check; el.hidden = !check; });
}
