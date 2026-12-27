/* The Enhancements menu (docs/ENHANCEMENTS_MENU_SPEC.md). Rows are updated in place, so the once-a-second
   figures never take the focus or the scroll position away. Uses `send`, `state` and `closePlayerModal` of controls.js. */
const enhancementModal = document.getElementById("enhancementModal");
const enhancementPanelTitle = document.getElementById("enhancementPanelTitle");
const enhancementCloseButton = document.getElementById("enhancementCloseButton");
const enhancementPicture = document.getElementById("enhancementPicture");
const enhancementPerformance = document.getElementById("enhancementPerformance");
const enhancementGroups = document.getElementById("enhancementGroups");
const enhancementLegend = document.getElementById("enhancementLegend");
const enhancementOriginalButton = document.getElementById("enhancementOriginalButton");
const enhancementAnimationRow = document.getElementById("enhancementAnimationRow");
const enhancementAnimationLabel = document.getElementById("enhancementAnimationLabel");
const enhancementAnimationDescription = document.getElementById("enhancementAnimationDescription");
const enhancementAnimationError = document.getElementById("enhancementAnimationError");
const enhancementRows = new Map();

const enhancementText = (element, text) => {
  if (element.textContent !== text) element.textContent = text;
};

const enhancementElement = (tag, className, parent) => {
  const element = document.createElement(tag);
  element.className = className;
  parent.appendChild(element);
  return element;
};

const createEnhancementRow = (id, parent, count) => {
  const row = enhancementElement("div", "enhancement-row", parent);
  row.dataset.feature = id;
  const text = enhancementElement("div", "enhancement-row-text", row);
  const name = enhancementElement("div", "enhancement-row-name", text);
  const label = enhancementElement("span", "", name);
  const star = enhancementElement("span", "enhancement-star", name);
  star.textContent = "★";
  const choices = enhancementElement("div", "enhancement-choices", row);
  choices.setAttribute("role", "group");
  const buttons = Array.from({ length: count }, (_, index) => {
    const button = enhancementElement("button", "enhancement-choice", choices);
    button.type = "button";
    button.addEventListener("click", event => {
      event.stopPropagation();
      send(`enhancement:${id}`, index);
    });
    return button;
  });
  return {
    row, label, star, choices, buttons,
    detail: enhancementElement("div", "panel-context", text),
    warning: enhancementElement("div", "panel-context enhancement-error", text),
  };
};

const renderEnhancementGroups = model => {
  const groups = Array.isArray(model.groups) ? model.groups : [];
  const labelsOf = row => row.options?.length ? row.options : model.choiceLabels || [];
  const ids = groups.flatMap(group => group.rows.map(row => `${row.id}:${labelsOf(row).length}`)).join();
  if (enhancementGroups.dataset.ids !== ids) {
    enhancementGroups.dataset.ids = ids;
    enhancementGroups.replaceChildren();
    enhancementRows.clear();
    groups.forEach(group => {
      const section = enhancementElement("div", "enhancement-group", enhancementGroups);
      enhancementElement("div", "enhancement-group-title", section).textContent = group.title;
      group.rows.forEach(row => enhancementRows.set(row.id, createEnhancementRow(row.id, section, labelsOf(row).length)));
    });
  }
  groups.forEach(group => group.rows.forEach(row => {
    const view = enhancementRows.get(row.id);
    enhancementText(view.label, row.label);
    view.choices.setAttribute("aria-label", row.label);
    view.star.hidden = !row.recommended;
    view.star.title = model.recommendedLabel || "";
    view.row.classList.toggle("running", Boolean(row.running));
    enhancementText(view.detail, row.detail || "");
    enhancementText(view.warning, row.warning || "");
    view.buttons.forEach((button, index) => {
      enhancementText(button, labelsOf(row)[index] || "");
      button.classList.toggle("selected", row.choice === index);
      button.setAttribute("aria-pressed", row.choice === index ? "true" : "false");
    });
  }));
};

const renderEnhancementModal = () => {
  const model = state.enhancement || {};
  enhancementText(enhancementPanelTitle, model.panelTitle || "Enhancements");
  enhancementText(enhancementCloseButton, state.panelCloseLabel || "Close");
  enhancementText(enhancementPicture, model.picture || "");
  enhancementText(enhancementPerformance, model.performance || "");
  enhancementText(enhancementLegend, `★ ${model.recommendedLabel || ""}`);
  enhancementText(enhancementOriginalButton, model.originalLabel || "");
  renderEnhancementGroups(model);
  const hasRows = enhancementRows.size > 0;
  enhancementLegend.hidden = !hasRows;
  enhancementOriginalButton.hidden = !hasRows;
  enhancementAnimationRow.hidden = !model.animationAvailable;
  const checked = Boolean(model.animationChecked);
  enhancementAnimationRow.setAttribute("aria-checked", checked ? "true" : "false");
  enhancementAnimationRow.classList.toggle("checked", checked);
  enhancementText(enhancementAnimationLabel, model.animationLabel || "Animation");
  enhancementText(enhancementAnimationDescription, model.animationDescription || "");
  enhancementText(enhancementAnimationError, model.animationError || "");
};

/* The first arrow key goes to a choice; true when it did. Inside the menu the keys move on from there. */
const enterEnhancementMenu = () => {
  if (enhancementModal.contains(document.activeElement)) return false;
  const choices = Array.from(enhancementModal.querySelectorAll(".enhancement-choice")).filter(button => button.offsetWidth > 0);
  const first = choices.find(button => button.classList.contains("selected")) || choices[0];
  first?.focus();
  return Boolean(first);
};

enhancementCloseButton.addEventListener("click", event => {
  event.stopPropagation();
  closePlayerModal();
});

enhancementAnimationRow.addEventListener("click", event => {
  event.stopPropagation();
  send("enhancementAnimationToggle", 0);
});

/* Held by pointer, Space or Enter; every way of letting go ends it. */
let enhancementOriginalShown = false;
const showEnhancementOriginal = shown => {
  if (enhancementOriginalShown === shown) return;
  enhancementOriginalShown = shown;
  enhancementOriginalButton.classList.toggle("selected", shown);
  send("enhancementOriginal", shown ? 1 : 0);
};
enhancementOriginalButton.addEventListener("click", event => event.stopPropagation());
enhancementOriginalButton.addEventListener("pointerdown", event => {
  if (event.button !== 0) return;
  enhancementOriginalButton.setPointerCapture?.(event.pointerId);
  showEnhancementOriginal(true);
});
["pointerup", "pointercancel", "lostpointercapture", "blur"].forEach(type =>
  enhancementOriginalButton.addEventListener(type, () => showEnhancementOriginal(false)));
enhancementOriginalButton.addEventListener("keydown", event => {
  if (event.code !== "Space" && event.code !== "Enter") return;
  event.preventDefault();
  event.stopPropagation();
  showEnhancementOriginal(true);
});
enhancementOriginalButton.addEventListener("keyup", event => {
  if (event.code !== "Space" && event.code !== "Enter") return;
  event.stopPropagation();
  showEnhancementOriginal(false);
});
