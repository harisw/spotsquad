// Swaps in each new status table the server sends, until the run ends. Then the page has other buttons to offer.
const status = document.getElementById("status");
const events = new EventSource(status.dataset.events);
events.addEventListener("status", (event) => { status.innerHTML = event.data; }); // escaped by Thymeleaf
events.addEventListener("end", () => {
  events.close();
  location.reload();
});
events.addEventListener("unavailable", () => {
  events.close();
  document.getElementById("unavailable").hidden = false;
});
