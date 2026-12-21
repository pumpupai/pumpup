const form = document.querySelector("form");
const button = form.querySelector('button[type="submit"]');

// Submit stays off until the Turnstile widget has a token, and goes off again when the token expires or fails
window.onTurnstileSolved = () => { button.disabled = false; };
window.onTurnstileLost = () => { button.disabled = true; };
// the widget's script loads async, so it may have solved before this file ran
if (form.querySelector('[name="cf-turnstile-response"]')?.value) button.disabled = false;

// once the form is sent, turn Submit off so a second press can't drop the upload in progress
form.addEventListener("submit", () => {
  button.disabled = true;
  button.textContent = "Sending, please wait...";
});
