(function () {
  "use strict";

  var POLL_MS = 2000;
  var MIN_PASSWORD_BYTES = 8;
  var MAX_PASSWORD_BYTES = 72;
  var CURRENCY_SYMBOLS = { INR: "\u20B9", USD: "$", EUR: "\u20AC", GBP: "\u00A3" };

  var titleEl = document.getElementById("app-title");
  var userBarEl = document.getElementById("user-bar");
  var userNameEl = document.getElementById("user-name");
  var logoutBtn = document.getElementById("logout-button");
  var initErrorEl = document.getElementById("init-error");
  var noticeEl = document.getElementById("notice");
  var errorEl = document.getElementById("error");

  var authSectionEl = document.getElementById("auth-section");
  var authHeadingEl = document.getElementById("auth-heading");
  var authSubtitleEl = document.getElementById("auth-subtitle");
  var authFormEl = document.getElementById("auth-form");
  var authNameFieldEl = document.getElementById("auth-name-field");
  var authNameInput = document.getElementById("auth-name");
  var authEmailInput = document.getElementById("auth-email");
  var authPasswordInput = document.getElementById("auth-password");
  var authPasswordRulesEl = document.getElementById("auth-password-rules");
  var ruleLengthEl = document.getElementById("rule-length");
  var ruleLetterEl = document.getElementById("rule-letter");
  var ruleNumberEl = document.getElementById("rule-number");
  var ruleSpecialEl = document.getElementById("rule-special");
  var authPendingHintEl = document.getElementById("auth-pending-hint");
  var authSubmitBtn = document.getElementById("auth-submit");
  var authSwitchBtn = document.getElementById("auth-switch");

  var workspaceEl = document.getElementById("workspace");
  var tabPaymentBtn = document.getElementById("tab-payment");
  var tabInvoiceBtn = document.getElementById("tab-invoice");
  var billingFormEl = document.getElementById("billing-form");
  var currencySymbolEl = document.getElementById("currency-symbol");
  var amountInput = document.getElementById("billing-amount");
  var currencySelect = document.getElementById("billing-currency");
  var customerInput = document.getElementById("billing-customer");
  var actorInput = document.getElementById("billing-actor");
  var submitBtn = document.getElementById("billing-submit");
  var emptyStateEl = document.getElementById("empty-state");
  var entriesListEl = document.getElementById("entries-list");

  var entryType = "payment.received";
  var authMode = "login";
  var isAuthBusy = false;
  var isSubmitting = false;
  var currentUser = null;
  var csrfInfo = null;
  var pollTimer = null;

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
    return d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", hour12: false });
  }

  function formatMoney(amount, currency) {
    var num = Number(amount);
    if (!Number.isFinite(num)) {
      return "No amount";
    }
    var code = (currency || "INR").toUpperCase();
    var locale = code === "INR" ? "en-IN" : undefined;
    try {
      return new Intl.NumberFormat(locale, {
        style: "currency",
        currency: code,
        maximumFractionDigits: num % 1 === 0 ? 0 : 2,
      }).format(num);
    } catch (err) {
      return code + " " + num.toLocaleString();
    }
  }

  function parseError(response, fallback) {
    return response
      .json()
      .catch(function () {
        return null;
      })
      .then(function (body) {
        var msg = fallback;
        if (body && Array.isArray(body.fieldErrors) && body.fieldErrors.length > 0) {
          msg = body.fieldErrors
            .map(function (fe) {
              return fe.message || fe.field;
            })
            .filter(Boolean)
            .join(" ");
        } else if (body && typeof body.message === "string" && body.message) {
          msg = body.message;
        }
        var err = new Error(msg || "Request failed (" + response.status + ")");
        err.status = response.status;
        throw err;
      });
  }

  function readJson(url, options) {
    var opts = Object.assign({ credentials: "same-origin" }, options || {});
    return fetch(url, opts).then(function (res) {
      if (!res.ok) {
        return parseError(res, "Request failed (" + res.status + ")");
      }
      if (res.status === 204) {
        return null;
      }
      return res.json();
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

  function sendPost(url, body, allowRetry) {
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
      .then(function (res) {
        if (res.status === 403 && allowRetry !== false) {
          return fetchCsrfToken().then(function () {
            return sendPost(url, body, false);
          });
        }
        if (!res.ok) {
          return parseError(res, "Request failed (" + res.status + ")");
        }
        if (res.status === 204) {
          return null;
        }
        return res.json();
      });
  }

  function setEntryType(nextType) {
    entryType = nextType;
    var isPay = nextType === "payment.received";
    tabPaymentBtn.className = "tab" + (isPay ? " tab-active" : "");
    tabInvoiceBtn.className = "tab" + (!isPay ? " tab-active" : "");
    tabPaymentBtn.setAttribute("aria-pressed", String(isPay));
    tabInvoiceBtn.setAttribute("aria-pressed", String(!isPay));
    submitBtn.textContent = isPay ? "Record payment" : "Create invoice";
  }

  function updateCurrencySymbol() {
    var code = (currencySelect.value || "INR").toUpperCase();
    currencySymbolEl.textContent = CURRENCY_SYMBOLS[code] || code;
  }

  function statusInfo(entry) {
    var raw = entry && entry.status ? entry.status : "PENDING";
    if (raw === "SENT") {
      return { text: "In EventRipple", cls: "entry-status status-sent" };
    }
    if (raw === "FAILED") {
      var reason = entry && entry.lastError ? ": " + entry.lastError : "";
      return { text: "Not accepted" + reason, cls: "entry-status status-failed" };
    }
    return { text: "Waiting to send", cls: "entry-status status-pending" };
  }

  function parseRecordData(raw) {
    if (!raw) return {};
    if (typeof raw === "object") return raw;
    if (typeof raw === "string") {
      try {
        var parsed = JSON.parse(raw);
        return parsed && typeof parsed === "object" ? parsed : {};
      } catch (err) {
        return {};
      }
    }
    return {};
  }

  function evaluatePasswordChecks(pw) {
    var bytes = utf8ByteLength(pw);
    return {
      length: pw.length >= MIN_PASSWORD_BYTES && bytes <= MAX_PASSWORD_BYTES,
      letter: /[A-Za-z]/.test(pw),
      number: /[0-9]/.test(pw),
      special: /[^A-Za-z0-9\s]/.test(pw),
    };
  }

  function isValidEmail(val) {
    return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(val.trim());
  }

  function updateRegisterReadiness() {
    var isReg = authMode === "register";
    var checks = evaluatePasswordChecks(authPasswordInput.value);
    ruleLengthEl.setAttribute("data-met", String(checks.length));
    ruleLetterEl.setAttribute("data-met", String(checks.letter));
    ruleNumberEl.setAttribute("data-met", String(checks.number));
    ruleSpecialEl.setAttribute("data-met", String(checks.special));

    if (!isReg) {
      authSubmitBtn.hidden = false;
      authPendingHintEl.hidden = true;
      return;
    }
    var ready =
      authNameInput.value.trim().length > 0 &&
      isValidEmail(authEmailInput.value) &&
      checks.length &&
      checks.letter &&
      checks.number &&
      checks.special;
    authSubmitBtn.hidden = !ready;
    authPendingHintEl.hidden = ready;
  }

  function renderEntries(records, outbox) {
    var outboxByRecord = new Map();
    outbox.forEach(function (entry) {
      outboxByRecord.set(entry.recordId, entry);
    });

    entriesListEl.textContent = "";
    if (!Array.isArray(records) || records.length === 0) {
      emptyStateEl.hidden = false;
      entriesListEl.hidden = true;
      return;
    }
    emptyStateEl.hidden = true;
    entriesListEl.hidden = false;

    records.forEach(function (record) {
      var outboxRow = outboxByRecord.get(record.id);
      var info = statusInfo(outboxRow);
      var row = document.createElement("article");
      row.className = "entry-row";

      var main = document.createElement("div");
      main.className = "entry-main";

      var title = document.createElement("div");
      title.className = "entry-title";
      title.textContent =
        record.type === "payment.received"
          ? "Payment from " + record.subject
          : "Invoice for " + record.subject;

      var meta = document.createElement("div");
      meta.className = "entry-meta";
      meta.textContent = record.actor
        ? formatTime(record.createdAt) + " · " + record.actor
        : formatTime(record.createdAt);

      var status = document.createElement("div");
      status.className = info.cls;
      status.textContent = info.text;

      main.appendChild(title);
      main.appendChild(meta);
      main.appendChild(status);

      var amountEl = document.createElement("div");
      amountEl.className = "entry-amount";
      var data = parseRecordData(record.data);
      if (data.amount !== undefined && data.amount !== null && data.amount !== "") {
        amountEl.textContent = formatMoney(data.amount, data.currency);
      } else {
        amountEl.textContent = "No amount";
      }

      row.appendChild(main);
      row.appendChild(amountEl);
      entriesListEl.appendChild(row);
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
        renderEntries(results[0], results[1]);
      })
      .catch(function (err) {
        if (err && err.status === 401) {
          handleUnauthorized();
        }
      });
  }

  function setAuthMode(mode) {
    authMode = mode;
    var isReg = mode === "register";
    authHeadingEl.textContent = isReg ? "Create account" : "Sign in";
    authSubtitleEl.textContent = isReg
      ? "Register an account to record payments and invoices."
      : "Sign in to record payments and invoices.";
    authNameFieldEl.hidden = !isReg;
    authPasswordRulesEl.hidden = !isReg;
    authPasswordInput.setAttribute("autocomplete", isReg ? "new-password" : "current-password");
    authSubmitBtn.textContent = isReg ? "Create account" : "Sign in";
    authSwitchBtn.textContent = isReg ? "Sign in instead" : "Create account";
    showMessage(errorEl, "");
    updateRegisterReadiness();
  }

  function showAuthScreen(message) {
    currentUser = null;
    stopPolling();
    userBarEl.hidden = true;
    workspaceEl.hidden = true;
    authSectionEl.hidden = false;
    entriesListEl.textContent = "";
    emptyStateEl.hidden = false;
    entriesListEl.hidden = true;
    if (message) {
      showMessage(noticeEl, message);
    }
  }

  function showSignedIn(user) {
    currentUser = user;
    userNameEl.textContent = user.displayName || user.email || "";
    userBarEl.hidden = false;
    authSectionEl.hidden = true;
    workspaceEl.hidden = false;
    actorInput.value = user.displayName || "";
    authPasswordInput.value = "";
    loadRecent();
    startPolling();
  }

  function setAuthBusy(busy) {
    isAuthBusy = busy;
    authNameInput.disabled = busy;
    authEmailInput.disabled = busy;
    authPasswordInput.disabled = busy;
    authSubmitBtn.disabled = busy;
    authSwitchBtn.disabled = busy;
    authSubmitBtn.textContent = busy
      ? authMode === "register"
        ? "Creating..."
        : "Signing in..."
      : authMode === "register"
        ? "Create account"
        : "Sign in";
  }

  function handleAuthSubmit(event) {
    event.preventDefault();
    if (isAuthBusy) return;
    showMessage(errorEl, "");
    showMessage(noticeEl, "");

    var email = authEmailInput.value.trim();
    var password = authPasswordInput.value;
    var displayName = authNameInput.value.trim();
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
      var pwChecks = evaluatePasswordChecks(password);
      if (!pwChecks.length || !pwChecks.letter || !pwChecks.number || !pwChecks.special) {
        showMessage(errorEl, "Error: Meet all password requirements before creating an account.");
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
        authNameInput.value = "";
        authPasswordInput.value = "";
        showSignedIn(user);
      })
      .catch(function (err) {
        showMessage(errorEl, "Error: " + (err && err.message ? err.message : "Could not sign in."));
      })
      .finally(function () {
        setAuthBusy(false);
      });
  }

  function handleLogout() {
    showMessage(errorEl, "");
    logoutBtn.disabled = true;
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
        showMessage(errorEl, "Error: " + (err && err.message ? err.message : "Could not log out."));
      })
      .finally(function () {
        logoutBtn.disabled = false;
      });
  }

  function handleBillingSubmit(event) {
    event.preventDefault();
    if (isSubmitting || !currentUser) return;
    showMessage(errorEl, "");
    showMessage(noticeEl, "");

    var rawAmount = amountInput.value.replace(/,/g, "").trim();
    var numAmount = Number(rawAmount);
    var customer = customerInput.value.trim();
    var actor = actorInput.value.trim();
    var currency = (currencySelect.value || "INR").toUpperCase();

    if (!rawAmount || !Number.isFinite(numAmount) || numAmount < 0) {
      showMessage(errorEl, "Error: Enter a valid amount.");
      return;
    }
    if (!customer) {
      showMessage(errorEl, "Error: Enter a customer name.");
      return;
    }

    var payload = {
      type: entryType,
      subject: customer,
      data: { amount: numAmount, currency: currency },
    };
    if (actor) {
      payload.actor = actor;
    }

    isSubmitting = true;
    submitBtn.disabled = true;
    submitBtn.textContent = "Saving...";

    sendPost("/api/records", payload)
      .then(function () {
        customerInput.value = "";
        showMessage(noticeEl, "Saved. Delivery status updates below.");
        return loadRecent();
      })
      .catch(function (err) {
        if (err && err.status === 401) {
          handleUnauthorized();
          return;
        }
        showMessage(errorEl, "Error: " + (err && err.message ? err.message : "Could not save."));
      })
      .finally(function () {
        isSubmitting = false;
        submitBtn.disabled = false;
        setEntryType(entryType);
      });
  }

  tabPaymentBtn.addEventListener("click", function () {
    setEntryType("payment.received");
  });
  tabInvoiceBtn.addEventListener("click", function () {
    setEntryType("invoice.created");
  });
  currencySelect.addEventListener("change", updateCurrencySymbol);
  billingFormEl.addEventListener("submit", handleBillingSubmit);
  authFormEl.addEventListener("submit", handleAuthSubmit);
  authNameInput.addEventListener("input", updateRegisterReadiness);
  authEmailInput.addEventListener("input", updateRegisterReadiness);
  authPasswordInput.addEventListener("input", updateRegisterReadiness);
  authSwitchBtn.addEventListener("click", function () {
    showMessage(noticeEl, "");
    setAuthMode(authMode === "login" ? "register" : "login");
  });
  logoutBtn.addEventListener("click", handleLogout);

  updateCurrencySymbol();
  setEntryType("payment.received");

  readJson("/api/app-info")
    .then(function (info) {
      titleEl.textContent = "Billing desk";
      document.title = (info && info.displayName ? info.displayName : "Billing") + " desk";
      return fetchCsrfToken()
        .then(function () {
          return readJson("/api/auth/me");
        })
        .then(showSignedIn)
        .catch(function () {
          setAuthMode("login");
          showAuthScreen("");
        });
    })
    .catch(function (err) {
      titleEl.textContent = "Unavailable";
      showMessage(
        initErrorEl,
        "Error: " + (err && err.message ? err.message : "Could not load app details.")
      );
    });
})();
