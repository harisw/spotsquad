for (const form of document.querySelectorAll("form[data-confirm-delete]")) {
  form.addEventListener("submit", (event) => {
    const levels = new FormData(form).getAll("level");
    const confirmed = levels.length > 0
      && confirm(`Delete ${levels.length} level(s) for good? This can't be undone.\n\n${levels.join("\n")}`);
    if (!confirmed) event.preventDefault();
  });
}
