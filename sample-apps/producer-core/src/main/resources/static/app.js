(function () {
  "use strict";

  var POLL_MS = 2000;

  var APP_CONFIGS = {
    billing: {
      subjectLabel: "Customer or invoice",
      subjectPlaceholder: "Acme",
      defaultActor: "Asha",
      showAmountFields: true,
      actions: [
        { type: "invoice.created", label: "Create invoice", primary: false, includeAmount: true },
        { type: "payment.received", label: "Record payment", primary: true, includeAmount: true },
      ],
    },
    crm: {
      subjectLabel: "Customer or deal",
      subjectPlaceholder: "Acme Corp",
      defaultActor: "Rohan",
      showAmountFields: true,
      actions: [
        { type: "customer.added", label: "Add customer", primary: false, includeAmount: false },
        { type: "deal.won", label: "Mark deal won", primary: true, includeAmount: true },
      ],
    },
    support: {
      subjectLabel: "Ticket ID",
      subjectPlaceholder: "TKT-101",
      defaultActor: "Neha",
      showAmountFields: false,
      actions: [
        { type: "ticket.opened", label: "Open ticket", primary: true, includeAmount: false },
        { type: "ticket.closed", label: "Close ticket", primary: false, includeAmount: false },
      ],
    },
  };

  var titleEl = document.getElementById("app-title");
  var initErrorEl = document.getElementById("init-error");
  var noticeEl = document.getElementById("notice");
  var errorEl = document.getElementById("error");
  var formSectionEl = document.getElementById("form-section");
  var listSectionEl = document.getElementById("list-section");
  var subjectLabelEl = document.getElementById("subject-label");
  var subjectInputEl = document.getElementById("sample-subject");
  var actorInputEl = document.getElementById("sample-actor");
  var amountFieldEl = document.getElementById("amount-field");
  var amountInputEl = document.getElementById("sample-amount");
  var currencyFieldEl = document.getElementById("currency-field");
  var currencyInputEl = document.getElementById("sample-currency");
  var actionButtonsEl = document.getElementById("action-buttons");
  var emptyStateEl = document.getElementById("empty-state");
  var eventsListEl = document.getElementById("events-list");

  var SVG_NS = "http://www.w3.org/2000/svg";

  // Simple stroke icon path data (mirrors Lucide 24x24 shapes using SVG DOM nodes only).
  var ICON_PATHS = {
    billing: ["M3 7h18v10H3z", "M3 10h18"],
    crm: ["M4 7h16v12H4z", "M9 7V5h6v2"],
    support: ["M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20z", "M12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8z"],
    "invoice.created": ["M6 3h9l4 4v14H6z", "M9 13h6", "M9 17h4"],
    "payment.received": ["M12 2v20", "M17 6H9.5a3.5 3.5 0 0 0 0 7h5a3.5 3.5 0 0 1 0 7H6"],
    "customer.added": ["M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2", "M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8z", "M19 8v6", "M16 11h6"],
    "deal.won": ["M6 9H4a2 2 0 0 1 0-4h2", "M18 9h2a2 2 0 0 0 0-4h-2", "M6 4h12v6a6 6 0 0 1-12 0z", "M12 16v4", "M8 20h8"],
    "ticket.opened": ["M3 9a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v2a2 2 0 0 0 0 4v2a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-2a2 2 0 0 0 0-4z"],
    "ticket.closed": ["M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20z", "M8 12l3 3 5-6"],
    fallback: ["M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20z", "M12 13a1 1 0 1 0 0-2 1 1 0 0 0 0 2z"],
  };

  function createIcon(name, size) {
    var paths = ICON_PATHS[name] || ICON_PATHS.fallback;
    var svg = document.createElementNS(SVG_NS, "svg");
    svg.setAttribute("width", String(size || 15));
    svg.setAttribute("height", String(size || 15));
    svg.setAttribute("viewBox", "0 0 24 24");
    svg.setAttribute("fill", "none");
    svg.setAttribute("stroke", "currentColor");
    svg.setAttribute("stroke-width", "1.75");
    svg.setAttribute("stroke-linecap", "round");
    svg.setAttribute("stroke-linejoin", "round");
    svg.setAttribute("aria-hidden", "true");
    paths.forEach(function (d) {
      var path = document.createElementNS(SVG_NS, "path");
      path.setAttribute("d", d);
      svg.appendChild(path);
    });
    return svg;
  }

  var activeConfig = null;
  var buttons = [];
  var isSubmitting = false;

  function showMessage(el, text) {
    if (!text) {
      el.hidden = true;
      el.textContent = "";
      return;
    }
    el.textContent = text;
    el.hidden = false;
  }

  function formatTime(iso) {
    var d = new Date(iso);
    if (Number.isNaN(d.getTime())) {
      return iso || "";
    }
    return d.toLocaleTimeString([], {
      hour: "2-digit",
      minute: "2-digit",
      second: "2-digit",
      hour12: false,
    });
  }

  function statusClass(status) {
    if (status === "SENT") return "status status-sent";
    if (status === "FAILED") return "status status-failed";
    return "status status-pending";
  }

  function readJson(url, options) {
    return fetch(url, options).then(function (response) {
      if (!response.ok) {
        return response
          .json()
          .catch(function () {
            return null;
          })
          .then(function (body) {
            var message =
              body && typeof body.message === "string" && body.message
                ? body.message
                : "Request failed (" + response.status + ")";
            throw new Error(message);
          });
      }
      return response.json();
    });
  }

  function setBusy(busyType) {
    isSubmitting = busyType !== null;
    subjectInputEl.disabled = isSubmitting;
    actorInputEl.disabled = isSubmitting;
    amountInputEl.disabled = isSubmitting;
    currencyInputEl.disabled = isSubmitting;
    buttons.forEach(function (entry) {
      entry.el.disabled = isSubmitting;
      entry.el.textContent = busyType === entry.action.type ? "Saving..." : entry.action.label;
    });
  }

  function renderEvents(records, outbox) {
    var outboxByRecordId = new Map();
    outbox.forEach(function (entry) {
      outboxByRecordId.set(entry.recordId, entry);
    });

    eventsListEl.textContent = "";
    if (!Array.isArray(records) || records.length === 0) {
      emptyStateEl.hidden = false;
      eventsListEl.hidden = true;
      return;
    }

    emptyStateEl.hidden = true;
    eventsListEl.hidden = false;

    records.forEach(function (record) {
      var entry = outboxByRecordId.get(record.id);
      var status = entry && entry.status ? entry.status : "PENDING";

      var row = document.createElement("article");
      row.className = "row";

      var main = document.createElement("div");
      main.className = "row-main";

      var titleWrap = document.createElement("div");
      titleWrap.className = "row-title-wrap";
      var iconWrap = document.createElement("span");
      iconWrap.className = "row-icon";
      iconWrap.appendChild(createIcon(record.type, 15));
      var title = document.createElement("span");
      title.className = "row-title";
      title.textContent = record.type + " " + record.subject;
      titleWrap.appendChild(iconWrap);
      titleWrap.appendChild(title);
      main.appendChild(titleWrap);

      var metaParts = [formatTime(record.createdAt)];
      if (record.actor) {
        metaParts.push(record.actor);
      }
      if (entry && typeof entry.attempts === "number") {
        metaParts.push("attempts " + entry.attempts);
      }
      var meta = document.createElement("span");
      meta.className = "row-meta";
      meta.textContent = metaParts.join(" · ");
      main.appendChild(meta);

      if (entry && entry.lastError) {
        var reason = document.createElement("span");
        reason.className = "row-error";
        reason.textContent = "Reason: " + entry.lastError;
        main.appendChild(reason);
      }

      var statusEl = document.createElement("span");
      statusEl.className = statusClass(status);
      statusEl.textContent = status;

      row.appendChild(main);
      row.appendChild(statusEl);
      eventsListEl.appendChild(row);
    });
  }

  function loadRecent() {
    return Promise.all([readJson("/api/records"), readJson("/api/outbox")])
      .then(function (results) {
        renderEvents(results[0], results[1]);
      })
      .catch(function () {
        // Keep previous list on transient poll failure.
      });
  }

  function handleAction(action) {
    if (isSubmitting || !activeConfig) {
      return;
    }
    showMessage(errorEl, "");
    showMessage(noticeEl, "");

    var trimmedSubject = subjectInputEl.value.trim();
    if (!trimmedSubject) {
      showMessage(errorEl, "Error: Enter " + activeConfig.subjectLabel.toLowerCase() + ".");
      return;
    }

    var payload = {
      type: action.type,
      subject: trimmedSubject,
    };

    var trimmedActor = actorInputEl.value.trim();
    if (trimmedActor) {
      payload.actor = trimmedActor;
    }

    if (action.includeAmount) {
      var rawAmount = amountInputEl.value.trim();
      var numericAmount = Number(rawAmount);
      if (!rawAmount || !Number.isFinite(numericAmount) || numericAmount < 0) {
        showMessage(errorEl, "Error: Enter a valid amount.");
        return;
      }
      var trimmedCurrency = currencyInputEl.value.trim().toUpperCase();
      payload.data = {
        amount: numericAmount,
        currency: trimmedCurrency || "INR",
      };
    }

    setBusy(action.type);
    readJson("/api/records", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
    })
      .then(function () {
        subjectInputEl.value = "";
        showMessage(noticeEl, "Saved. Delivery status updates below.");
        return loadRecent();
      })
      .catch(function (err) {
        showMessage(
          errorEl,
          "Error: " + (err && err.message ? err.message : "Could not save this action.")
        );
      })
      .finally(function () {
        setBusy(null);
      });
  }

  function initApp(info) {
    var key = String(info && info.source ? info.source : "").toLowerCase();
    var config = APP_CONFIGS[key];
    if (!config) {
      throw new Error("Unsupported app source: " + key);
    }

    activeConfig = config;
    document.body.setAttribute("data-source", key);
    var displayName = info.displayName || key;
    document.title = displayName + " - EventRipple";
    titleEl.textContent = displayName;

    var headerEl = titleEl.parentElement;
    if (headerEl && !document.getElementById("source-badge")) {
      var badge = document.createElement("span");
      badge.id = "source-badge";
      badge.className = "source-badge";
      badge.appendChild(createIcon(key, 14));
      var badgeLabel = document.createElement("span");
      badgeLabel.textContent = key;
      badge.appendChild(badgeLabel);
      var row = document.createElement("div");
      row.className = "header-row";
      headerEl.insertBefore(row, titleEl);
      row.appendChild(titleEl);
      row.appendChild(badge);
    }

    subjectLabelEl.textContent = config.subjectLabel;
    subjectInputEl.placeholder = config.subjectPlaceholder;
    actorInputEl.value = config.defaultActor;

    amountFieldEl.hidden = !config.showAmountFields;
    currencyFieldEl.hidden = !config.showAmountFields;

    actionButtonsEl.textContent = "";
    buttons = [];
    config.actions.forEach(function (action) {
      var button = document.createElement("button");
      button.type = "button";
      button.className = "button " + (action.primary ? "button-primary" : "button-secondary");
      button.textContent = action.label;
      button.addEventListener("click", function () {
        handleAction(action);
      });
      actionButtonsEl.appendChild(button);
      buttons.push({ el: button, action: action });
    });

    formSectionEl.hidden = false;
    listSectionEl.hidden = false;

    loadRecent();
    window.setInterval(loadRecent, POLL_MS);
  }

  readJson("/api/app-info")
    .then(initApp)
    .catch(function (err) {
      titleEl.textContent = "Unavailable";
      showMessage(
        initErrorEl,
        "Error: " + (err && err.message ? err.message : "Could not load app details.")
      );
    });
})();
