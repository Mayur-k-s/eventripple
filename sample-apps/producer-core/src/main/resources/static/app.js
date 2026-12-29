(function () {
  "use strict";

  var POLL_MS = 2000;
  var MIN_PASSWORD_BYTES = 8;
  var MAX_PASSWORD_BYTES = 72;

  var APP_CONFIGS = {
    billing: {
      subjectLabel: "Customer or invoice",
      subjectPlaceholder: "Acme",
      showAmountFields: true,
      actions: [
        { type: "invoice.created", label: "Create invoice", primary: false, includeAmount: true },
        { type: "payment.received", label: "Record payment", primary: true, includeAmount: true },
      ],
    },
    crm: {
      subjectLabel: "Customer or deal",
      subjectPlaceholder: "Acme Corp",
      showAmountFields: true,
      actions: [
        { type: "customer.added", label: "Add customer", primary: false, includeAmount: false },
        { type: "deal.won", label: "Mark deal won", primary: true, includeAmount: true },
      ],
    },
    support: {
      subjectLabel: "Ticket ID",
      subjectPlaceholder: "TKT-101",
      showAmountFields: false,
      actions: [
        { type: "ticket.opened", label: "Open ticket", primary: true, includeAmount: false },
        { type: "ticket.closed", label: "Close ticket", primary: false, includeAmount: false },
      ],
    },
  };

  var titleEl = document.getElementById("app-title");
  var userBarEl = document.getElementById("user-bar");
  var userNameEl = document.getElementById("user-name");
  var userEmailEl = document.getElementById("user-email");
  var logoutButtonEl = document.getElementById("logout-button");
  var initErrorEl = document.getElementById("init-error");
  var noticeEl = document.getElementById("notice");
  var errorEl = document.getElementById("error");

  var authSectionEl = document.getElementById("auth-section");
  var authHeadingEl = document.getElementById("auth-heading");
  var authSubtitleEl = document.getElementById("auth-subtitle");
  var authFormEl = document.getElementById("auth-form");
  var authNameFieldEl = document.getElementById("auth-name-field");
  var authNameInputEl = document.getElementById("auth-name");
  var authEmailInputEl = document.getElementById("auth-email");
  var authPasswordInputEl = document.getElementById("auth-password");
  var authPasswordHintEl = document.getElementById("auth-password-hint");
  var authSubmitEl = document.getElementById("auth-submit");
  var authSwitchEl = document.getElementById("auth-switch");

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

  var activeConfig = null;
  var buttons = [];
  var isSubmitting = false;
  var authMode = "login";
  var isAuthBusy = false;
  var currentUser = null;
  var csrfInfo = null;
  var pollTimer = null;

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

  function showMessage(el, text) {
    if (!text) {
      el.hidden = true;
      el.textContent = "";
      return;
    }
    el.textContent = text;
    el.hidden = false;
  }

  function utf8ByteLength(value) {
    if (typeof TextEncoder === "function") {
      return new TextEncoder().encode(value).length;
    }
    return value.length;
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

  function parseError(response, fallbackMessage) {
    return response
      .json()
      .catch(function () {
        return null;
      })
      .then(function (body) {
        var message = fallbackMessage;
        if (body && Array.isArray(body.fieldErrors) && body.fieldErrors.length > 0) {
          message = body.fieldErrors
            .map(function (fe) {
              return fe.message || fe.field;
            })
            .filter(Boolean)
            .join(" ");
        } else if (body && typeof body.message === "string" && body.message) {
          message = body.message;
        }
        var err = new Error(message || "Request failed (" + response.status + ")");
        err.status = response.status;
        throw err;
      });
  }

  function readJson(url, options) {
    var opts = Object.assign({ credentials: "same-origin" }, options || {});
    return fetch(url, opts).then(function (response) {
      if (!response.ok) {
        return parseError(response, "Request failed (" + response.status + ")");
      }
      if (response.status === 204) {
        return null;
      }
      return response.json();
    });
  }

  function fetchCsrfToken() {
    return readJson("/api/auth/csrf").then(function (data) {
      csrfInfo = {
        headerName: data && data.headerName ? data.headerName : "X-XSRF-TOKEN",
        token: data && data.token ? data.token : "",
      };
      return csrfInfo;
    });
  }

  function sendPost(url, body, allowCsrfRetry) {
    var ready = csrfInfo && csrfInfo.token ? Promise.resolve(csrfInfo) : fetchCsrfToken();
    return ready
      .then(function (csrf) {
        var headers = { "Content-Type": "application/json" };
        headers[csrf.headerName] = csrf.token;
        return fetch(url, {
          method: "POST",
          credentials: "same-origin",
          headers: headers,
          body: body === undefined ? "{}" : JSON.stringify(body),
        });
      })
      .then(function (response) {
        if (response.status === 403 && allowCsrfRetry !== false) {
          return fetchCsrfToken().then(function () {
            return sendPost(url, body, false);
          });
        }
        if (!response.ok) {
          return parseError(response, "Request failed (" + response.status + ")");
        }
        if (response.status === 204) {
          return null;
        }
        return response.json();
      });
  }

  function stopPolling() {
    if (pollTimer !== null) {
      window.clearInterval(pollTimer);
      pollTimer = null;
    }
  }

  function startPolling() {
    stopPolling();
    pollTimer = window.setInterval(loadRecent, POLL_MS);
  }

  function setAuthMode(mode) {
    authMode = mode;
    var isRegister = mode === "register";
    authHeadingEl.textContent = isRegister ? "Create account" : "Sign in";
    authSubtitleEl.textContent = isRegister
      ? "Register an account to send events from this app."
      : "Sign in to send events from this app.";
    authNameFieldEl.hidden = !isRegister;
    authPasswordHintEl.hidden = !isRegister;
    authPasswordInputEl.setAttribute("autocomplete", isRegister ? "new-password" : "current-password");
    authSubmitEl.textContent = isRegister ? "Create account" : "Sign in";
    authSwitchEl.textContent = isRegister ? "Sign in instead" : "Create account";
    showMessage(errorEl, "");
  }

  function showAuthScreen(message) {
    currentUser = null;
    stopPolling();
    userBarEl.hidden = true;
    formSectionEl.hidden = true;
    listSectionEl.hidden = true;
    authSectionEl.hidden = false;
    eventsListEl.textContent = "";
    emptyStateEl.hidden = false;
    eventsListEl.hidden = true;
    if (message) {
      showMessage(noticeEl, message);
    }
  }

  function showSignedIn(user) {
    currentUser = user;
    userNameEl.textContent = user.displayName || user.email;
    userEmailEl.textContent = user.email || "";
    userBarEl.hidden = false;
    authSectionEl.hidden = true;
    formSectionEl.hidden = false;
    listSectionEl.hidden = false;
    actorInputEl.value = user.displayName || "";
    authPasswordInputEl.value = "";
    loadRecent();
    startPolling();
  }

  function setAuthBusy(busy) {
    isAuthBusy = busy;
    authNameInputEl.disabled = busy;
    authEmailInputEl.disabled = busy;
    authPasswordInputEl.disabled = busy;
    authSubmitEl.disabled = busy;
    authSwitchEl.disabled = busy;
    authSubmitEl.textContent = busy
      ? authMode === "register"
        ? "Creating..."
        : "Signing in..."
      : authMode === "register"
        ? "Create account"
        : "Sign in";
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

  function handleUnauthorized() {
    showMessage(errorEl, "");
    showAuthScreen("Your session expired. Sign in again.");
  }

  function loadRecent() {
    if (!currentUser) {
      return Promise.resolve();
    }
    return Promise.all([readJson("/api/records"), readJson("/api/outbox")])
      .then(function (results) {
        renderEvents(results[0], results[1]);
      })
      .catch(function (err) {
        if (err && err.status === 401) {
          handleUnauthorized();
        }
      });
  }

  function handleAuthSubmit(event) {
    event.preventDefault();
    if (isAuthBusy) {
      return;
    }
    showMessage(errorEl, "");
    showMessage(noticeEl, "");

    var email = authEmailInputEl.value.trim();
    var password = authPasswordInputEl.value;
    var displayName = authNameInputEl.value.trim();

    if (authMode === "register" && !displayName) {
      showMessage(errorEl, "Error: Enter your name.");
      return;
    }
    if (!email || email.indexOf("@") === -1) {
      showMessage(errorEl, "Error: Enter a valid email address.");
      return;
    }
    if (!password) {
      showMessage(errorEl, "Error: Enter your password.");
      return;
    }
    if (authMode === "register") {
      var byteCount = utf8ByteLength(password);
      if (byteCount < MIN_PASSWORD_BYTES || byteCount > MAX_PASSWORD_BYTES) {
        showMessage(errorEl, "Error: Password must be between 8 and 72 UTF-8 bytes.");
        return;
      }
    }

    var endpoint = authMode === "register" ? "/api/auth/register" : "/api/auth/login";
    var payload =
      authMode === "register"
        ? { email: email, displayName: displayName, password: password }
        : { email: email, password: password };

    setAuthBusy(true);
    sendPost(endpoint, payload)
      .then(function (user) {
        authNameInputEl.value = "";
        authPasswordInputEl.value = "";
        showSignedIn(user);
      })
      .catch(function (err) {
        showMessage(
          errorEl,
          "Error: " + (err && err.message ? err.message : "Could not sign in.")
        );
      })
      .finally(function () {
        setAuthBusy(false);
      });
  }

  function handleLogout() {
    showMessage(errorEl, "");
    logoutButtonEl.disabled = true;
    sendPost("/api/auth/logout", {})
      .then(function () {
        csrfInfo = null;
        return fetchCsrfToken().catch(function () {
          return null;
        });
      })
      .then(function () {
        setAuthMode("login");
        showAuthScreen("You have logged out.");
      })
      .catch(function (err) {
        if (err && err.status === 401) {
          setAuthMode("login");
          showAuthScreen("You have logged out.");
          return;
        }
        showMessage(
          errorEl,
          "Error: " + (err && err.message ? err.message : "Could not log out.")
        );
      })
      .finally(function () {
        logoutButtonEl.disabled = false;
      });
  }

  function handleAction(action) {
    if (isSubmitting || !activeConfig || !currentUser) {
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
    sendPost("/api/records", payload)
      .then(function () {
        subjectInputEl.value = "";
        showMessage(noticeEl, "Saved. Delivery status updates below.");
        return loadRecent();
      })
      .catch(function (err) {
        if (err && err.status === 401) {
          handleUnauthorized();
          return;
        }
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

    var headerGroupEl = titleEl.parentElement;
    if (headerGroupEl && !document.getElementById("source-badge")) {
      var badge = document.createElement("span");
      badge.id = "source-badge";
      badge.className = "source-badge";
      badge.appendChild(createIcon(key, 14));
      var badgeLabel = document.createElement("span");
      badgeLabel.textContent = key;
      badge.appendChild(badgeLabel);
      var row = document.createElement("div");
      row.className = "header-row";
      headerGroupEl.insertBefore(row, titleEl);
      row.appendChild(titleEl);
      row.appendChild(badge);
    }

    subjectLabelEl.textContent = config.subjectLabel;
    subjectInputEl.placeholder = config.subjectPlaceholder;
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

    authFormEl.addEventListener("submit", handleAuthSubmit);
    authSwitchEl.addEventListener("click", function () {
      showMessage(noticeEl, "");
      setAuthMode(authMode === "login" ? "register" : "login");
    });
    logoutButtonEl.addEventListener("click", handleLogout);

    return fetchCsrfToken()
      .then(function () {
        return readJson("/api/auth/me");
      })
      .then(function (user) {
        showSignedIn(user);
      })
      .catch(function () {
        setAuthMode("login");
        showAuthScreen("");
      });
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
