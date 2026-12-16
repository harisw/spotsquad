// Swaps in each new status table the server sends, until the run ends.
const status = document.getElementById("status");
const events = new EventSource(status.dataset.events);
events.addEventListener("status", (event) => { status.innerHTML = event.data; }); // escaped by Thymeleaf
events.addEventListener("end", () => events.close());
events.addEventListener("unavailable", () => {
  events.close();
  document.getElementById("unavailable").hidden = false;
});
