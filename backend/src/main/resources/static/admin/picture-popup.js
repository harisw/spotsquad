// Without this script, the links still open the picture.
const popup = document.getElementById("picture");
document.addEventListener("click", (event) => {
  const link = event.target.closest("a[data-picture]");
  if (!link || event.ctrlKey || event.metaKey) return; // a new tab still works
  event.preventDefault();
  popup.querySelector("h2").textContent = link.dataset.picture;
  popup.querySelector("img").src = link.href;
  popup.querySelector("p").textContent = link.dataset.reasons;
  const download = popup.querySelector("a");
  download.href = link.href;
  download.download = `${link.dataset.picture}.png`;
  popup.showModal();
});
