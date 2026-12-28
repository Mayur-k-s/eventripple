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

      var title = document.createElement("span");
      title.className = "row-title";
      title.textContent = record.type + " " + record.subject;
      main.appendChild(title);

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
    var displayName = info.displayName || key;
    document.title = displayName + " - EventRipple";
    titleEl.textContent = displayName;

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
