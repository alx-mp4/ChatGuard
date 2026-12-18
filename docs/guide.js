// Each HTML page has its own headings, examples and reading order even without JavaScript.
(() => {
  const sheets = [...document.querySelectorAll("[data-guide-page]")];
  const bundled = sheets.length > 0;
  const page = guideIndex.find(entry => location.pathname.endsWith("/" + entry.href));
  const pageUrl = href => bundled ? "#page-" + href.replace(/\.html$/, "") : href;
  const sticker = document.querySelector(".brand .version");
  const motion = matchMedia("(prefers-reduced-motion: reduce)");
  function updateSticker() {
    const url = sticker.src.split("#")[0];
    sticker.src = motion.matches ? url + "#still" : url;
  }
  updateSticker();
  motion.addEventListener("change", updateSticker);

  // Preserve links shared when the guide lived in a single document.
  function openLegacyLink() {
    const id = location.hash.slice(1);
    if (!id || page) return;
    const dest = guideIndex.find(entry => entry.topics.some(t => t.id === id || t.anchors.includes(id)));
    if (dest) location.replace(dest.href + (dest.topics[0].id === id ? "" : location.hash));
  }
  if (!bundled) {
    openLegacyLink();
    window.addEventListener("hashchange", openLegacyLink);
  }

  document.querySelector(".directory-link").remove();
  document.querySelector(".bar").insertAdjacentHTML("beforeend", `
      <button id="menu" type="button" aria-controls="chapters" aria-expanded="false">
        <span>Chapters</span><svg viewBox="0 0 20 20" aria-hidden="true"><path d="m5 8 5 5 5-5"/></svg>
      </button>
      <nav id="chapters" aria-label="Chapters"></nav>
      <div class="tools">
        <button id="find" type="button" title="Search the guide (/)" aria-label="Search the guide" aria-haspopup="dialog">
          <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="10.5" cy="10.5" r="7"/><path d="m16 16 5 5"/></svg>
        </button>
        <a class="back" href="${bundled ? "https://github.com/alx-mp4/ChatGuard#readme" : "../README.md"}" aria-label="Back to README"><span>README</span><svg viewBox="0 0 20 20" aria-hidden="true"><path d="M5 15 15 5M6 5h9v9"/></svg></a>
      </div>`);
  document.querySelector("header").insertAdjacentHTML("afterend", `
    <div class="wrap subnav">
    <nav id="topics" aria-label="Features in this chapter"></nav>
    <nav class="pager" aria-label="Browse features">
      <a id="previous" rel="prev" aria-label="Previous feature"><svg viewBox="0 0 20 20" aria-hidden="true"><path d="M17 10H3m6-6-6 6 6 6"/></svg></a>
      <a id="next" rel="next" aria-label="Next feature"><svg viewBox="0 0 20 20" aria-hidden="true"><path d="M3 10h14m-6-6 6 6-6 6"/></svg></a>
    </nav>
  </div>`);
  document.body.insertAdjacentHTML("beforeend", `
  <dialog id="search" aria-label="Search the guide">
    <div class="query">
      <input type="search" aria-label="Find a topic, command or setting" placeholder="Search the guide…" autofocus>
      <button type="button" aria-label="Close search">
        <svg viewBox="0 0 20 20" aria-hidden="true"><path d="M4 4 16 16M16 4 4 16"/></svg>
      </button>
    </div>
    <nav aria-label="Search results"></nav>
  </dialog>
  <dialog id="zoom" aria-label="Full-size example">
    <button type="button" aria-label="Close example">
      <svg viewBox="0 0 20 20" aria-hidden="true"><path d="M4 4 16 16M16 4 4 16"/></svg>
    </button>
  </dialog>`);

  function addLink(parent, url, title, active) {
    const link = document.createElement("a");
    link.href = pageUrl(url);
    link.textContent = title;
    if (active) link.setAttribute("aria-current", "page");
    parent.append(link);
  }

  const chapters = document.querySelector("#chapters");
  const links = document.querySelector("#topics");
  const menu = document.querySelector("#menu");
  const search = document.querySelector("#search");
  const input = search.querySelector("input");
  const results = search.querySelector("nav");
  const zoom = document.querySelector("#zoom");
  const find = document.querySelector("#find");
  const previous = document.querySelector("#previous");
  const next = document.querySelector("#next");
  function updateNavigation(page, root) {
    chapters.replaceChildren();
    links.replaceChildren();
    addLink(chapters, "index.html", "Overview", !page);
    let chapter;
    for (const entry of guideIndex) {
      if (entry.chapter !== chapter) {
        chapter = entry.chapter;
        addLink(chapters, entry.href, chapter, page?.chapter === chapter);
      }
      if (page?.chapter === entry.chapter) addLink(links, entry.href, entry.name, page === entry);
    }
    links.parentElement.hidden = !page;
    for (const arrow of [previous, next]) {
      const target = root.querySelector('footer [rel="' + arrow.rel + '"]');
      arrow.hidden = !target;
      if (target) {
        arrow.href = target.href;
        arrow.title = target.firstElementChild.textContent + " " + target.lastChild.textContent;
        arrow.setAttribute("aria-label", arrow.title);
      }
    }
    root.querySelector("main").classList.add("interactive");
  }

  // The portable guide uses the same navigation, with local anchors instead of files.
  function showSheet() {
    const target = document.getElementById(location.hash.slice(1));
    const sheet = target?.closest("[data-guide-page]") || sheets[0];
    for (const item of sheets) item.hidden = item !== sheet;
    document.title = sheet.querySelector("h1").textContent + " · ChatGuard";
    menu.setAttribute("aria-expanded", "false");
    updateNavigation(guideIndex.find(entry => entry.href === sheet.dataset.guidePage), sheet);
    const section = target && target !== sheet && sheet.contains(target);
    const heading = section ? target.querySelector("h2") || target : sheet.querySelector("h1");
    heading.tabIndex = -1;
    heading.focus({preventScroll: true});
    if (section) target.scrollIntoView();
    else window.scrollTo(0, 0);
  }

  if (bundled) {
    showSheet();
    window.addEventListener("hashchange", showSheet);
  } else {
    updateNavigation(page, document);
  }
  menu.onclick = () => menu.setAttribute("aria-expanded", String(menu.getAttribute("aria-expanded") !== "true"));
  document.addEventListener("click", event => {
    if (!event.target.closest("#menu")) menu.setAttribute("aria-expanded", "false");
  });

  // Swap in concrete arguments on the commands page only.
  const examples = document.querySelector("#examples");
  if (examples) {
    const args = [...document.querySelectorAll("[data-example]")];
    const syntax = args.map(arg => arg.textContent);
    examples.hidden = false;
    examples.onclick = () => {
      const active = document.querySelector("#command-list").classList.toggle("examples");
      args.forEach((arg, index) => arg.textContent = active ? arg.dataset.example : syntax[index]);
      examples.textContent = active ? "Show syntax" : "Show examples";
    };
  }

  const searchIndex = guideIndex.flatMap(entry => entry.topics.map(topic => ({
    url: (bundled ? "" : entry.href) + "#" + topic.id,
    title: topic.title,
    label: entry.name,
    text: [entry.chapter, entry.name, topic.words].join(" ").toLowerCase()
  })));

  function showResults() {
    // YAML examples often show parent keys on separate lines. Preserve literal queries like s.p.a.m.
    const words = input.value.toLowerCase().trim().split(/\s+/).flatMap(word =>
      /^[a-z][a-z-]+(?:\.[a-z-]+)+$/.test(word) && !searchIndex.some(item => item.text.includes(word))
        ? word.split(".") : [word]);
    results.replaceChildren();
    for (const { url, title, label, text } of searchIndex) {
      if (!words.every(word => text.includes(word))) continue;
      const link = document.createElement("a");
      link.href = url;
      link.textContent = title;
      const chapter = document.createElement("span");
      chapter.textContent = label;
      link.append(chapter);
      results.append(link);
    }
    if (!results.childElementCount) results.textContent = "No matching topics. Try a shorter search.";
    results.scrollTop = 0;
  }

  for (const image of document.querySelectorAll("figure img")) {
    const link = document.createElement("a");
    link.href = image.src;
    link.setAttribute("aria-label", "Enlarge example. " + image.alt);
    image.replaceWith(link);
    link.append(image);
    link.insertAdjacentHTML("beforeend", `
      <svg class="zoom-icon" viewBox="0 0 32 32" aria-hidden="true">
        <path d="M9 23 23 9M15 9H23V17M17 23H9V15"/>
      </svg>`);
    link.addEventListener("click", event => {
      if (event.ctrlKey || event.metaKey || event.shiftKey) return;
      event.preventDefault();
      const enlarged = new Image();
      enlarged.alt = image.alt;
      enlarged.src = image.src;
      if (image.closest(".maps")) enlarged.className = "map";
      if (image.closest(".discord")) enlarged.className = "discord";
      zoom.append(enlarged);
      zoom.showModal();
      zoom.scrollLeft = 0;
    });
  }
  zoom.addEventListener("close", () => zoom.querySelector("img")?.remove());
  for (const dialog of [search, zoom]) {
    dialog.addEventListener("click", event => {
      if (event.target === dialog || event.target.closest("button, a")) dialog.close();
    });
  }

  find.onclick = () => {
    input.value = "";
    showResults();
    search.showModal();
    input.focus();
  };
  input.oninput = showResults;
  input.onkeydown = event => {
    if (event.isComposing) return;
    if (event.key === "Escape") {
      // Some browsers otherwise clear the search box and leave the dialog open.
      event.preventDefault();
      search.close();
    } else if (event.key === "Enter") {
      event.preventDefault();
      results.querySelector("a")?.click();
    } else if (event.key === "ArrowDown") {
      event.preventDefault();
      results.querySelector("a")?.focus();
    }
  };
  document.addEventListener("keydown", event => {
    if (event.defaultPrevented || event.shiftKey || event.altKey || event.ctrlKey || event.metaKey || search.open || zoom.open) return;
    if (event.key === "Escape" && menu.getAttribute("aria-expanded") === "true") {
      menu.setAttribute("aria-expanded", "false");
      menu.focus();
    }
    if (event.key === "/") {
      event.preventDefault();
      find.click();
    }
    if (event.key === "ArrowLeft" && !previous.hidden) previous.click();
    if (event.key === "ArrowRight" && !next.hidden) next.click();
  });
})();
