// FGA-L stop alerts: Google Apps Script web app.
// Paste this into a new project at https://script.google.com, then
// Deploy > New deployment > Web app > Execute as: Me > Who has access: Anyone.
// Copy the Web app URL (ending in /exec) into FGA-L > More Options > Alerts.

// Optional: set a shared secret here and enter the same value as the token in FGA-L.
const EXPECTED_TOKEN = "";

function doPost(e) {
  try {
    const data = JSON.parse(e.postData.contents);

    if (EXPECTED_TOKEN && data.token !== EXPECTED_TOKEN) {
      return jsonResponse({ ok: false, error: "Invalid token" });
    }

    const to = (data.to && String(data.to).trim()) || Session.getActiveUser().getEmail();
    if (!to) {
      return jsonResponse({ ok: false, error: "No recipient email. Set a recipient in FGA-L." });
    }

    const subject = data.subject ? String(data.subject) : "[FGA] Script stopped";
    const body = data.body ? String(data.body) : JSON.stringify(data);

    MailApp.sendEmail({ to: to, subject: subject, body: body });
    return jsonResponse({ ok: true });
  } catch (err) {
    return jsonResponse({ ok: false, error: String(err && err.message ? err.message : err) });
  }
}

function jsonResponse(payload) {
  return ContentService
    .createTextOutput(JSON.stringify(payload))
    .setMimeType(ContentService.MimeType.JSON);
}
