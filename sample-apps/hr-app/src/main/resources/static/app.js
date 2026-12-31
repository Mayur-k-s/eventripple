(function () {
  "use strict";

  var POLL_MS = 2000;
  var MIN_PASSWORD_BYTES = 8;
  var MAX_PASSWORD_BYTES = 72;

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
  var leaveFormEl = document.getElementById("leave-form");
  var employeeInput = document.getElementById("leave-employee");
  var daysInput = document.getElementById("leave-days");
  var typeSelect = document.getElementById("leave-type");
  var actorInput = document.getElementById("leave-actor");
  var leaveSubmitBtn = document.getElementById("leave-submit");
  var pendingCountEl = document.getElementById("pending-count");
  var pendingEmptyEl = document.getElementById("pending-empty");
  var pendingListEl = document.getElementById("pending-list");
  var approvedCountEl = document.getElementById("approved-count");
  var approvedEmptyEl = document.getElementById("approved-empty");
  var approvedListEl = document.getElementById("approved-list");

  var authMode = "login";
  var isAuthBusy = false;
  var currentUser = null;
  var csrfInfo = null;
  var pollTimer = null;
  var approvingSubject = null;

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
    if (Number.isNaN(d.getTime())) return iso || "";
    return d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", hour12: false });
  }

  function parseRecordData(raw) {
    if (!raw) return {};
    if (typeof raw === "object") return raw;
    try {
      var parsed = JSON.parse(raw);
      return parsed && typeof parsed === "object" ? parsed : {};
    } catch (_err) {
      return {};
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
      if (!res.ok) return parseError(res, "Request failed (" + res.status + ")");
      if (res.status === 204) return null;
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
        if (!res.ok) return parseError(res, "Request failed (" + res.status + ")");
        if (res.status === 204) return null;
        return res.json();
      });
  }

  function statusInfo(entry) {
    var raw = entry && entry.status ? entry.status : "PENDING";
    if (raw === "SENT") {
      return { text: "In EventRipple", cls: "queue-status status-sent" };
    }
    if (raw === "FAILED") {
      var reason = entry && entry.lastError ? ": " + entry.lastError : "";
      return { text: "Not accepted" + reason, cls: "queue-status status-failed" };
    }
    return { text: "Waiting to send", cls: "queue-status status-pending" };
  }

  function buildRow(record, outboxRow, isPending) {
    var data = parseRecordData(record.data);
    var info = statusInfo(outboxRow);
    var row = document.createElement("article");
    row.className = "queue-row";

    var main = document.createElement("div");
    var nameEl = document.createElement("div");
    nameEl.className = "queue-name";
    nameEl.textContent = record.subject;

    var meta = document.createElement("div");
    meta.className = "queue-meta";
    var parts = [(isPending ? "Requested " : "Approved ") + formatTime(record.createdAt)];
    if (data.days) parts.push(data.days + " day(s)");
    if (data.leaveType) parts.push(data.leaveType);
    if (record.actor) parts.push(record.actor);
    meta.textContent = parts.join(" · ");

    var status = document.createElement("div");
    status.className = info.cls;
    status.textContent = info.text;

    main.appendChild(nameEl);
    main.appendChild(meta);
    main.appendChild(status);
    row.appendChild(main);

    if (isPending) {
      var approveBtn = document.createElement("button");
      approveBtn.type = "button";
      approveBtn.className = "btn-secondary";
      approveBtn.disabled = approvingSubject === record.subject;
      approveBtn.textContent = approvingSubject === record.subject ? "Approving..." : "Approve leave";
      approveBtn.addEventListener("click", function () {
        handleApprove(record);
      });
      row.appendChild(approveBtn);
    }

    return row;
  }

  function renderQueue(records, outbox) {
    var outboxByRecord = new Map();
    outbox.forEach(function (entry) {
      outboxByRecord.set(entry.recordId, entry);
    });

    var latestByEmployee = new Map();
    var safeRecords = Array.isArray(records) ? records : [];
    safeRecords.forEach(function (record) {
      var key = String(record.subject || "").trim();
      if (!key) return;
      if (!latestByEmployee.has(key)) {
        latestByEmployee.set(key, record);
      }
    });

    var pending = [];
    var approved = [];
    latestByEmployee.forEach(function (record) {
      if (record.type === "leave.requested") {
        pending.push(record);
      } else {
        approved.push(record);
      }
    });

    pendingCountEl.textContent = String(pending.length);
    approvedCountEl.textContent = String(approved.length);

    pendingListEl.textContent = "";
    if (pending.length === 0) {
      pendingEmptyEl.hidden = false;
      pendingListEl.hidden = true;
    } else {
      pendingEmptyEl.hidden = true;
      pendingListEl.hidden = false;
      pending.forEach(function (rec) {
        pendingListEl.appendChild(buildRow(rec, outboxByRecord.get(rec.id), true));
      });
    }

    approvedListEl.textContent = "";
    if (approved.length === 0) {
      approvedEmptyEl.hidden = false;
      approvedListEl.hidden = true;
    } else {
      approvedEmptyEl.hidden = true;
      approvedListEl.hidden = false;
      approved.forEach(function (rec) {
        approvedListEl.appendChild(buildRow(rec, outboxByRecord.get(rec.id), false));
      });
    }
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
    if (!currentUser) return Promise.resolve();
    return Promise.all([readJson("/api/records"), readJson("/api/outbox")])
      .then(function (results) {
        renderQueue(results[0], results[1]);
      })
      .catch(function (err) {
        if (err && err.status === 401) handleUnauthorized();
      });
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

  function setAuthMode(mode) {
    authMode = mode;
    var isReg = mode === "register";
    authHeadingEl.textContent = isReg ? "Create account" : "Sign in";
    authSubtitleEl.textContent = isReg
      ? "Register an account to manage leave requests."
      : "Sign in to submit and approve leave requests.";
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
    pendingListEl.textContent = "";
    approvedListEl.textContent = "";
    pendingEmptyEl.hidden = false;
    approvedEmptyEl.hidden = false;
    pendingListEl.hidden = true;
    approvedListEl.hidden = true;
    if (message) showMessage(noticeEl, message);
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

  function handleLeaveSubmit(event) {
    event.preventDefault();
    if (!currentUser) return;
    showMessage(errorEl, "");
    showMessage(noticeEl, "");

    var subject = employeeInput.value.trim();
    var days = Number(daysInput.value || 1);
    var leaveType = typeSelect.value;
    var actor = actorInput.value.trim();
    if (!subject) {
      showMessage(errorEl, "Error: Enter an employee name.");
      return;
    }

    var payload = {
      type: "leave.requested",
      subject: subject,
      data: { days: Number.isFinite(days) && days > 0 ? days : 1, leaveType: leaveType },
    };
    if (actor) payload.actor = actor;

    leaveSubmitBtn.disabled = true;
    leaveSubmitBtn.textContent = "Submitting...";
    sendPost("/api/records", payload)
      .then(function () {
        employeeInput.value = "";
        showMessage(noticeEl, "Leave requested. Delivery status updates below.");
        return loadRecent();
      })
      .catch(function (err) {
        if (err && err.status === 401) {
          handleUnauthorized();
          return;
        }
        showMessage(errorEl, "Error: " + (err && err.message ? err.message : "Could not request leave."));
      })
      .finally(function () {
        leaveSubmitBtn.disabled = false;
        leaveSubmitBtn.textContent = "Request leave";
      });
  }

  function handleApprove(record) {
    if (!currentUser || approvingSubject !== null) return;
    showMessage(errorEl, "");
    showMessage(noticeEl, "");

    var data = parseRecordData(record.data);
    var actor = actorInput.value.trim();
    var payload = {
      type: "leave.approved",
      subject: record.subject,
      data: data,
    };
    if (actor) payload.actor = actor;

    approvingSubject = record.subject;
    loadRecent();
    sendPost("/api/records", payload)
      .then(function () {
        showMessage(noticeEl, "Leave approved. Delivery status updates below.");
      })
      .catch(function (err) {
        if (err && err.status === 401) {
          handleUnauthorized();
          return;
        }
        showMessage(errorEl, "Error: " + (err && err.message ? err.message : "Could not approve leave."));
      })
      .finally(function () {
        approvingSubject = null;
        loadRecent();
      });
  }

  leaveFormEl.addEventListener("submit", handleLeaveSubmit);
  authFormEl.addEventListener("submit", handleAuthSubmit);
  authNameInput.addEventListener("input", updateRegisterReadiness);
  authEmailInput.addEventListener("input", updateRegisterReadiness);
  authPasswordInput.addEventListener("input", updateRegisterReadiness);
  authSwitchBtn.addEventListener("click", function () {
    showMessage(noticeEl, "");
    setAuthMode(authMode === "login" ? "register" : "login");
  });
  logoutBtn.addEventListener("click", handleLogout);

  readJson("/api/app-info")
    .then(function (info) {
      titleEl.textContent = "People & leave";
      document.title = (info && info.displayName ? info.displayName : "HR") + " - People & leave";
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
