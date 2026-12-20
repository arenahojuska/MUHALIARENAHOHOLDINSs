/* What the practice pages do. Every page runs only the parts it has elements for. */
(() => {
  const $ = id => document.getElementById(id);
  const show = (el, text, kind) => { el.textContent = text; el.className = "message " + kind; el.hidden = false; };

  // Same top menu on every page
  const pages = [["index.html", "Home"], ["login.html", "Log in"], ["forms.html", "Forms"], ["leave.html", "Leave request"], ["long.html", "Long page"], ["second.html", "Second page"],
    ["dialogs.html", "Dialogs"], ["frames.html", "Frames"], ["tabs.html", "Tabs"], ["downloads.html", "Downloads"],
    ["tables.html", "Employees"], ["mouse.html", "Mouse"], ["slow.html", "Slow page"], ["late.html", "Late buttons"]];
  const here = location.pathname.split("/").pop() || "index.html";
  const nav = document.querySelector("header.site nav");
  if (nav) nav.innerHTML = pages.map(([href, name]) => `<a href="${href}"${href === here ? ' aria-current="page"' : ""}>${name}</a>`).join("");

  // Log in: tester / Password1
  const login = $("loginForm");
  if (login) login.addEventListener("submit", e => {
    e.preventDefault();
    const ok = $("username").value === "tester" && $("password").value === "Password1";
    if (!ok) return show($("loginError"), "Wrong username or password", "bad");
    const remember = $("remember").checked ? "&remember=yes" : "";
    location.href = "welcome.html?user=" + encodeURIComponent($("username").value) + remember;
  });

  // Welcome page
  const welcome = $("welcomeText");
  if (welcome) {
    const q = new URLSearchParams(location.search);
    welcome.textContent = "Welcome, " + (q.get("user") || "guest");
    $("rememberText").textContent = q.get("remember") ? "You will stay logged in." : "You will be logged out when you close the browser.";
  }

  // Forms: a hidden element that appears after 2 seconds
  const late = $("lateMessage");
  if (late) setTimeout(() => { late.hidden = false; }, 2000);

  // Forms: a button that becomes enabled after typing
  const code = $("code"), apply = $("applyCode");
  if (code) {
    code.addEventListener("input", () => { apply.disabled = code.value.trim() === ""; });
    apply.addEventListener("click", () => show($("codeResult"), "Code applied: " + code.value.trim(), "good"));
  }

  // Forms: the summary shows what was chosen
  const summary = $("saveChoices");
  if (summary) summary.addEventListener("click", () => {
    const news = [...document.querySelectorAll("input[name=news]:checked")].map(x => x.value).join(", ") || "none";
    const contact = document.querySelector("input[name=contact]:checked")?.value || "none";
    show($("choices"), `Name: ${$("fullName").value}; Country: ${$("country").value}; News: ${news}; Contact: ${contact}`, "good");
  });

  // Forms: file upload
  const file = $("upload");
  if (file) file.addEventListener("change", () => {
    const names = [...file.files].map(f => f.name).join(", ");
    $("uploadResult").textContent = names ? "Chosen: " + names : "No file chosen";
  });

  // Leave request: submitting more days than the balance is refused, and the page reports a server error too
  const submit = $("submitLeave");
  if (submit) {
    submit.addEventListener("click", async () => {
      const days = Number($("days").value);
      $("leaveSummary").textContent = `You asked for ${$("days").value || 0} days of ${$("leaveType").value} leave.`;
      if (days > 15) {
        show($("message"), "You only have 15 days of leave left.", "bad");
        await new Promise(r => setTimeout(r, 500));
        console.error("Leave request refused: balance is 15 days, asked for " + days);
        await fetch("api/leave", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ days }) }).catch(() => {});
      } else if (days > 0) show($("message"), "Request saved", "good");
      else show($("message"), "Enter the number of days", "bad");
    });
    $("saveRequest").addEventListener("click", () => show($("message"), "Draft saved", "good"));
    $("cancelRequest").addEventListener("click", () => {
      if (confirm("Are you sure?")) show($("message"), "Request cancelled", "good");
      else show($("message"), "Request kept", "good");
    });
  }
})();
