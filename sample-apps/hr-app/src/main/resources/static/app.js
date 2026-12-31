(function () {
  "use strict";

  var POLL_MS = 2000;
  var MIN_PASSWORD_BYTES = 8;
  var MAX_PASSWORD_BYTES = 72;

  var titleEl = document.getElementById("app-title");
  var userBarEl = document.getElementById("user-bar");
  var userNameEl = document.getElementById("user-name");
  var userRoleEl = document.getElementById("user-role");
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
  var leaveSubmitBtn = document.getElementById("leave-submit");
  var submitterNoteEl = document.getElementById("submitter-note");
  var pendingHeadingEl = document.getElementById("pending-heading");
  var pendingCountEl = document.getElementById("pending-count");
  var pendingEmptyEl = document.getElementById("pending-empty");
  var pendingListEl = document.getElementById("pending-list");
  var decidedHeadingEl = document.getElementById("decided-heading");
  var decidedCountEl = document.getElementById("decided-count");
  var decidedEmptyEl = document.getElementById("decided-empty");
  var decidedListEl = document.getElementById("decided-list");

  var authMode = "login";
  var isAuthBusy = false;
  var currentUser = null;
  var csrfInfo = null;
  var pollTimer = null;
  var decidingId = null;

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

  function roleLabel(role) {
    return role === "HR_ADMIN" ? "HR Admin" : "Employee";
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
          return fetchCsrfToken().then(function (fresh) {
            return res
              .json()
              .catch(function () {
                return null;
              })
              .then(function (bodyObj) {
                var msg = bodyObj && bodyObj.message ? String(bodyObj.message) : "";
                if (msg.toLowerCase().indexOf("csrf") !== -1 && fresh && fresh.token) {
                  return sendPost(url, body, false);
                }
                var err = new Error(msg || "Forbidden (403)");
                err.status = 403;
                throw err;
              });
          });
        }
        if (!res.ok) return parseError(res, "Request failed (" + res.status + ")");
        if (res.status === 204) return null;
        return res.json();
      });
  }

  function deliveryInfo(status, lastError) {
    var raw = status || "PENDING";
    if (raw === "SENT") {
      return { text: "In EventRipple", cls: "queue-status status-sent" };
    }
    if (raw === "FAILED") {
      var reason = lastError ? ": " + lastError : "";
      return { text: "Not accepted" + reason, cls: "queue-status status-failed" };
    }
    return { text: "Waiting to send", cls: "queue-status status-pending" };
  }

  function buildRow(req) {
    var isPending = req.status === "PENDING";
    var isApprover = currentUser && currentUser.role === "HR_ADMIN";
    var isOwnRequest = currentUser && req.requestedByUserId === currentUser.id;
    var row = document.createElement("article");
    row.className = "queue-row";

    var main = document.createElement("div");
    main.className = "queue-main";

    var titleLine = document.createElement("div");
    titleLine.className = "queue-title-line";

    var idEl = document.createElement("span");
    idEl.className = "request-id";
    idEl.textContent = "#" + req.id;

    var nameEl = document.createElement("span");
    nameEl.className = "queue-name";
    nameEl.textContent = req.employeeName;

    var pillEl = document.createElement("span");
    pillEl.className = "state-pill state-" + String(req.status || "PENDING").toLowerCase();
    pillEl.textContent = req.status;

    titleLine.appendChild(idEl);
    titleLine.appendChild(nameEl);
    titleLine.appendChild(pillEl);

    var meta = document.createElement("div");
    meta.className = "queue-meta";
    var parts = [
      req.days + " day(s)",
      req.leaveType,
      "Requested by " + req.requestedByName + " at " + formatTime(req.requestedAt),
    ];
    if (!isPending && req.decidedByName) {
      parts.push(
        (req.status === "APPROVED" ? "Approved" : "Rejected") +
          " by " +
          req.decidedByName +
          " at " +
          formatTime(req.decidedAt)
      );
    }
    meta.textContent = parts.join(" · ");

    main.appendChild(titleLine);
    main.appendChild(meta);

    if (req.decisionNote) {
      var noteEl = document.createElement("div");
      noteEl.className = "queue-note";
      noteEl.textContent = "Note: " + req.decisionNote;
      main.appendChild(noteEl);
    }

    var dStatus = isPending ? req.requestDeliveryStatus : req.decisionDeliveryStatus;
    var dErr = isPending ? req.requestLastError : req.decisionLastError;
    var info = deliveryInfo(dStatus, dErr);
    var status = document.createElement("div");
    status.className = info.cls;
    status.textContent = info.text;
    main.appendChild(status);

    row.appendChild(main);

    if (isPending) {
      var actions = document.createElement("div");
      actions.className = "row-actions";
      if (isApprover && !isOwnRequest) {
        var approveBtn = document.createElement("button");
        approveBtn.type = "button";
        approveBtn.className = "btn-secondary";
        approveBtn.disabled = decidingId === req.id;
        approveBtn.textContent = decidingId === req.id ? "Saving..." : "Approve";
        approveBtn.addEventListener("click", function () {
          handleDecision(req, "approve");
        });

        var rejectBtn = document.createElement("button");
        rejectBtn.type = "button";
        rejectBtn.className = "btn-danger-outline";
        rejectBtn.disabled = decidingId === req.id;
        rejectBtn.textContent = "Reject";
        rejectBtn.addEventListener("click", function () {
          handleDecision(req, "reject");
        });

        actions.appendChild(approveBtn);
        actions.appendChild(rejectBtn);
      } else {
        var hint = document.createElement("span");
        hint.className = "review-hint";
        hint.textContent = isApprover
          ? "Your request — another HR admin must review"
          : "Awaiting HR review";
        actions.appendChild(hint);
      }
      row.appendChild(actions);
    }

    return row;
  }

  function renderQueue(requests) {
    var safeList = Array.isArray(requests) ? requests : [];
    var pending = [];
    var decided = [];
    safeList.forEach(function (req) {
      if (req.status === "PENDING") {
        pending.push(req);
      } else {
        decided.push(req);
      }
    });

    pendingCountEl.textContent = String(pending.length);
    decidedCountEl.textContent = String(decided.length);

    pendingListEl.textContent = "";
    if (pending.length === 0) {
      pendingEmptyEl.hidden = false;
      pendingListEl.hidden = true;
    } else {
      pendingEmptyEl.hidden = true;
      pendingListEl.hidden = false;
      pending.forEach(function (req) {
        pendingListEl.appendChild(buildRow(req));
      });
    }

    decidedListEl.textContent = "";
    if (decided.length === 0) {
      decidedEmptyEl.hidden = false;
      decidedListEl.hidden = true;
    } else {
      decidedEmptyEl.hidden = true;
      decidedListEl.hidden = false;
      decided.forEach(function (req) {
        decidedListEl.appendChild(buildRow(req));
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
    return readJson("/api/leave-requests")
      .then(function (requests) {
        renderQueue(requests);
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
      ? "New accounts start with the Employee role and can submit leave requests."
      : "Sign in to request or review leave. New accounts start as Employee.";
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
    decidedListEl.textContent = "";
    pendingEmptyEl.hidden = false;
    decidedEmptyEl.hidden = false;
    pendingListEl.hidden = true;
    decidedListEl.hidden = true;
    if (message) showMessage(noticeEl, message);
  }

  function showSignedIn(user) {
    currentUser = user;
    var label = roleLabel(user.role);
    userNameEl.textContent = user.displayName || user.email || "";
    userRoleEl.textContent = label;
    userRoleEl.className = "role-badge " + (user.role === "HR_ADMIN" ? "role-admin" : "role-employee");
    submitterNoteEl.textContent =
      "Submitting as " + (user.displayName || user.email) + " (verified server-side from your session).";
    pendingHeadingEl.textContent =
      user.role === "HR_ADMIN" ? "Pending leave requests (all)" : "Your pending leave requests";
    decidedHeadingEl.textContent =
      user.role === "HR_ADMIN" ? "Approved & rejected leave (all)" : "Your approved & rejected leave";
    userBarEl.hidden = false;
    authSectionEl.hidden = true;
    workspaceEl.hidden = false;
    authPasswordInput.value = "";
    loadRecent();
    startPolling();
  }

  function loadCurrentHrUser() {
    return readJson("/api/hr/me").then(showSignedIn);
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
      .then(function () {
        authNameInput.value = "";
        authPasswordInput.value = "";
        return loadCurrentHrUser();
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

    var employeeName = employeeInput.value.trim();
    var days = Number(daysInput.value || 1);
    var leaveType = typeSelect.value;
    if (!employeeName) {
      showMessage(errorEl, "Error: Enter an employee name.");
      return;
    }

    var payload = {
      employeeName: employeeName,
      days: Number.isFinite(days) && days > 0 ? Math.trunc(days) : 1,
      leaveType: leaveType,
    };

    leaveSubmitBtn.disabled = true;
    leaveSubmitBtn.textContent = "Submitting...";
    sendPost("/api/leave-requests", payload)
      .then(function (created) {
        employeeInput.value = "";
        showMessage(
          noticeEl,
          "Leave request #" + created.id + " submitted. Delivery status updates below."
        );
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

  function handleDecision(req, action) {
    if (!currentUser || decidingId !== null) return;
    showMessage(errorEl, "");
    showMessage(noticeEl, "");

    decidingId = req.id;
    loadRecent();
    sendPost("/api/leave-requests/" + encodeURIComponent(String(req.id)) + "/" + action, {})
      .then(function () {
        showMessage(
          noticeEl,
          "Leave request #" + req.id + (action === "approve" ? " approved." : " rejected.")
        );
      })
      .catch(function (err) {
        if (err && err.status === 401) {
          handleUnauthorized();
          return;
        }
        showMessage(errorEl, "Error: " + (err && err.message ? err.message : "Could not update leave request."));
      })
      .finally(function () {
        decidingId = null;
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
        .then(loadCurrentHrUser)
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
