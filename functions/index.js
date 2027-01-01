const { onDocumentCreated, onDocumentUpdated, onDocumentWritten } = require("firebase-functions/v2/firestore");
const { logger } = require("firebase-functions");
const admin = require("firebase-admin");

admin.initializeApp();

const db = admin.firestore();
const messaging = admin.messaging();

const SUPER_ADMIN_EMAILS = [
  "mosthassan.ye@gmail.com",
  "mosthassan.ye4@gmail.com",
];

const CHANNEL_FINANCIAL_ALERTS = "financial_alerts";
const DEEP_LINK_ADMIN_SUBSCRIPTION_REQUESTS = "admin_subscription_requests";
const DEEP_LINK_SUBSCRIPTION = "subscription";

function sanitizeEmailKey(email) {
  return String(email || "")
    .trim()
    .toLowerCase()
    .replace(/\./g, "_dot_")
    .replace(/@/g, "_at_");
}

function tierArabicLabel(tierRaw) {
  const normalized = String(tierRaw || "").trim().toUpperCase();
  if (normalized === "ENTERPRISE" || normalized === "PRO_MAX") {
    return "الباقة الشاملة Pro Max";
  }
  if (normalized === "PRO" || normalized === "PRO_ISP") {
    return "الباقة الاحترافية Pro ISP";
  }
  return "الباقة المجانية";
}

function isInvalidTokenError(code) {
  return (
    code === "messaging/registration-token-not-registered" ||
    code === "messaging/invalid-registration-token" ||
    code === "messaging/invalid-argument"
  );
}

/**
 * Resolves all Super Admin UIDs from `users_by_email`, `users`, and Firebase Auth.
 */
async function resolveSuperAdminUids() {
  const uids = new Set();

  for (const email of SUPER_ADMIN_EMAILS) {
    const emailLower = email.trim().toLowerCase();
    const sanitized = sanitizeEmailKey(emailLower);

    // 1) users_by_email/{sanitized}
    try {
      const idxDoc = await db.collection("users_by_email").doc(sanitized).get();
      if (idxDoc.exists) {
        const uid = String(idxDoc.get("uid") || "").trim();
        if (uid) uids.add(uid);
      }
    } catch (e) {
      logger.warn("users_by_email lookup failed", { email: emailLower, error: e.message });
    }

    // 2) users where email == emailLower
    try {
      const usersSnap = await db.collection("users").where("email", "==", emailLower).limit(3).get();
      usersSnap.forEach((doc) => {
        if (doc.id) uids.add(doc.id);
      });
    } catch (e) {
      logger.warn("users query failed", { email: emailLower, error: e.message });
    }

    // 3) Firebase Auth authoritative lookup
    try {
      const userRecord = await admin.auth().getUserByEmail(emailLower);
      if (userRecord && userRecord.uid) {
        uids.add(userRecord.uid);
      }
    } catch (e) {
      logger.debug("Auth getUserByEmail lookup skipped", { email: emailLower, error: e.message });
    }
  }

  return Array.from(uids);
}

/**
 * Sends an FCM push notification to all registered devices under `users/{uid}/fcmTokens`
 * and prunes dead/unregistered tokens automatically.
 */
async function sendFcmToUser(uid, { title, body, deepLinkTarget, referenceId, notificationId }) {
  const cleanUid = String(uid || "").trim();
  if (!cleanUid) return;

  const tokensSnap = await db
    .collection("users")
    .doc(cleanUid)
    .collection("fcmTokens")
    .get();

  if (tokensSnap.empty) {
    logger.info("No FCM tokens registered for user", { uid: cleanUid });
    return;
  }

  const tokenDocs = [];
  const tokens = [];
  tokensSnap.forEach((doc) => {
    const token = String(doc.get("token") || "").trim();
    if (token) {
      tokenDocs.push(doc.ref);
      tokens.push(token);
    }
  });

  if (tokens.length === 0) return;

  const message = {
    tokens,
    notification: {
      title,
      body,
    },
    android: {
      priority: "high",
      notification: {
        channelId: CHANNEL_FINANCIAL_ALERTS,
        sound: "default",
      },
    },
    data: {
      type: "SUBSCRIPTION_ALERT",
      title: String(title || ""),
      body: String(body || ""),
      deepLinkTarget: String(deepLinkTarget || DEEP_LINK_SUBSCRIPTION),
      referenceId: String(referenceId || ""),
      notificationId: String(notificationId || ""),
    },
  };

  const response = await messaging.sendEachForMulticast(message);
  logger.info("FCM multicast sent", {
    uid: cleanUid,
    successCount: response.successCount,
    failureCount: response.failureCount,
  });

  if (response.failureCount > 0) {
    const cleanupPromises = [];
    response.responses.forEach((res, idx) => {
      if (!res.success && res.error && isInvalidTokenError(res.error.code)) {
        cleanupPromises.push(
          tokenDocs[idx].delete().catch((err) => {
            logger.warn("Failed to prune stale FCM token", { uid: cleanUid, error: err.message });
          })
        );
      }
    });
    if (cleanupPromises.length > 0) {
      await Promise.all(cleanupPromises);
    }
  }
}

/**
 * 1) Fires when a customer submits a manual subscription transfer request.
 * Notifies all Super Admins via FCM push + in-app notification inbox.
 */
exports.onSubscriptionRequestCreated = onDocumentCreated(
  "subscription_requests/{requestId}",
  async (event) => {
    const snap = event.data;
    if (!snap) return;

    const requestId = event.params.requestId;
    const data = snap.data() || {};
    const status = String(data.status || "PENDING").toUpperCase();
    if (status !== "PENDING") return;

    const userEmail = String(data.userEmail || data.userId || "عميل").trim();
    const tierAr = tierArabicLabel(data.requestedTier);
    const months = Number(data.durationMonths || 1);
    const expectedAmount = Number(data.expectedAmount || 0);
    const currencyCode = String(data.currencyCode || "").trim();
    const amount = expectedAmount > 0
      ? `${expectedAmount}${currencyCode ? ` ${currencyCode}` : ""}`
      : String(data.amountText || "").trim();
    const title = "طلب تفعيل اشتراك جديد بانتظار المراجعة";
    const body = `المستخدم: ${userEmail} — ${tierAr} (${months} شهر)${amount ? ` • ${amount}` : ""}`;

    const adminUids = await resolveSuperAdminUids();
    if (adminUids.length === 0) {
      logger.warn("No Super Admin UIDs resolved for subscription request alert", { requestId });
      return;
    }

    const nowMs = Date.now();
    await Promise.all(
      adminUids.map(async (adminUid) => {
        const notifId = `admin_sub_req_${requestId}`;
        try {
          await db
            .collection("users")
            .doc(adminUid)
            .collection("notifications")
            .doc(notifId)
            .set(
              {
                recipientUid: adminUid,
                senderUid: String(data.userId || ""),
                networkId: "",
                title,
                body,
                type: "SUBSCRIPTION_ALERT",
                deepLinkTarget: DEEP_LINK_ADMIN_SUBSCRIPTION_REQUESTS,
                referenceId: requestId,
                isRead: false,
                createdAtEpochMs: nowMs,
              },
              { merge: true }
            );
        } catch (err) {
          logger.warn("Failed to write admin inbox notification", { adminUid, error: err.message });
        }

        await sendFcmToUser(adminUid, {
          title,
          body,
          deepLinkTarget: DEEP_LINK_ADMIN_SUBSCRIPTION_REQUESTS,
          referenceId: requestId,
          notificationId: notifId,
        });
      })
    );
  }
);

/**
 * 2) Fires whenever `users/{uid}/subscription/status` is created or updated by Super Admin.
 * Sends an instant FCM push notification to the customer's devices.
 */
exports.onSubscriptionStatusUpdated = onDocumentWritten(
  "users/{uid}/subscription/{docId}",
  async (event) => {
    if (event.params.docId !== "status") return;

    const after = event.data && event.data.after && event.data.after.exists
      ? event.data.after.data()
      : null;
    if (!after) return;

    const before = event.data && event.data.before && event.data.before.exists
      ? event.data.before.data()
      : null;

    const uid = event.params.uid;
    const afterTier = String(after.tier || "FREE").toUpperCase();
    const beforeTier = before ? String(before.tier || "FREE").toUpperCase() : "FREE";
    const afterExpiry = Number(after.expirationEpochMs ?? after.expiryEpochMs ?? 0);
    const beforeExpiry = before ? Number(before.expirationEpochMs ?? before.expiryEpochMs ?? 0) : 0;
    const afterActive = after.isActive !== false && afterTier !== "FREE";

    // Avoid duplicate pushes when nothing meaningful changed
    if (before && beforeTier === afterTier && beforeExpiry === afterExpiry && (before.isActive !== false) === afterActive) {
      return;
    }

    const tierAr = tierArabicLabel(afterTier);
    const notifId = `sub_status_${uid}_${after.updatedAt || after.updatedAtEpochMs || Date.now()}`;

    let title;
    let body;
    if (afterActive && afterTier !== "FREE") {
      const expiryDateStr = afterExpiry > 0
        ? new Date(afterExpiry).toISOString().slice(0, 10)
        : "";
      title = `تم تفعيل اشتراكك بنجاح: ${tierAr}`;
      body = expiryDateStr
        ? `تم تحديث حسابك إلى ${tierAr} وهو سارٍ حتى ${expiryDateStr}. افتح التطبيق لتطبيق المزايا فوراً.`
        : `تم تحديث حسابك إلى ${tierAr}. افتح التطبيق للاستفادة من جميع المزايا.`;
    } else {
      title = "تحديث حالة الاشتراك";
      body = "تم تحويل اشتراك حسابك إلى الباقة المجانية. يمكنك مراجعة تفاصيل الباقة من شاشة الاشتراك.";
    }

    await sendFcmToUser(uid, {
      title,
      body,
      deepLinkTarget: DEEP_LINK_SUBSCRIPTION,
      referenceId: afterTier,
      notificationId: notifId,
    });
  }
);

/**
 * 3) Fires when a subscription request transitions from PENDING -> APPROVED or REJECTED.
 * Sends a targeted FCM push to the requesting customer (especially critical on REJECTED
 * where `users/{uid}/subscription/status` is not written).
 */
exports.onSubscriptionRequestReviewed = onDocumentUpdated(
  "subscription_requests/{requestId}",
  async (event) => {
    const before = event.data && event.data.before ? event.data.before.data() : null;
    const after = event.data && event.data.after ? event.data.after.data() : null;
    if (!before || !after) return;

    const prevStatus = String(before.status || "").toUpperCase();
    const nextStatus = String(after.status || "").toUpperCase();
    if (prevStatus === nextStatus) return;

    const userId = String(after.userId || "").trim();
    if (!userId) return;

    const requestId = event.params.requestId;
    const tierAr = tierArabicLabel(after.requestedTier);

    if (nextStatus === "REJECTED") {
      const reason = String(
        after.rejectionReason || after.adminNotes || "يرجى مراجعة بيانات سند التحويل وإعادة المحاولة."
      ).trim();
      await sendFcmToUser(userId, {
        title: "تعذّر قبول طلب الاشتراك",
        body: `تم رفض طلب ترقية (${tierAr}). السبب: ${reason}`,
        deepLinkTarget: DEEP_LINK_SUBSCRIPTION,
        referenceId: requestId,
        notificationId: `sub_req_rejected_${requestId}`,
      });
    } else if (nextStatus === "APPROVED") {
      await sendFcmToUser(userId, {
        title: "تمت الموافقة على طلب الاشتراك",
        body: `تم اعتماد حوالة اشتراكك في ${tierAr} وتفعيل الحساب سحابياً.`,
        deepLinkTarget: DEEP_LINK_SUBSCRIPTION,
        referenceId: requestId,
        notificationId: `sub_req_approved_${requestId}`,
      });
    }
  }
);

function tierRank(tierRaw) {
  const norm = String(tierRaw || "").trim().toUpperCase();
  if (norm === "ENTERPRISE" || norm === "PRO_MAX") return 2;
  if (norm === "PRO" || norm === "PRO_ISP") return 1;
  return 0;
}

/**
 * 4) Fires when an Activation Voucher transitions from UNUSED -> USED.
 * Atomically syncs the customer's authoritative `users/{usedByUid}/subscription/status`
 * and `admin_active_subscriptions/{usedByUid}` via Admin SDK with cumulative renewal support.
 */
exports.onActivationVoucherRedeemed = onDocumentUpdated(
  "activation_vouchers/{voucherCode}",
  async (event) => {
    const before = event.data && event.data.before ? event.data.before.data() : null;
    const after = event.data && event.data.after ? event.data.after.data() : null;
    if (!before || !after) return;

    const prevStatus = String(before.status || "").toUpperCase();
    const nextStatus = String(after.status || "").toUpperCase();
    if (prevStatus !== "UNUSED" || nextStatus !== "USED") return;

    const usedByUid = String(after.usedByUid || "").trim();
    if (!usedByUid || usedByUid.startsWith("DIRECT:") || usedByUid.startsWith("LOCAL_")) {
      return;
    }

    const voucherCode = event.params.voucherCode;
    const voucherTier = String(after.tier || "PRO").trim().toUpperCase();
    if (tierRank(voucherTier) <= 0) return;

    const durationMonths = Math.max(1, Number(after.durationMonths || 1));
    const dayMs = 24 * 60 * 60 * 1000;
    const nowMs = Date.now();
    const baseMs = Number(after.usedAtEpochMs || 0) > 0 ? Number(after.usedAtEpochMs) : nowMs;
    const resellerName = String(after.issuedByResellerName || "").trim();

    const subRef = db.collection("users").doc(usedByUid).collection("subscription").doc("status");
    const mirrorRef = db.collection("admin_active_subscriptions").doc(usedByUid);
    const userRef = db.collection("users").doc(usedByUid);

    await db.runTransaction(async (tx) => {
      const [subSnap, userSnap] = await Promise.all([tx.get(subRef), tx.get(userRef)]);
      const existing = subSnap.exists ? (subSnap.data() || {}) : {};
      const userData = userSnap.exists ? (userSnap.data() || {}) : {};

      const existingTier = String(existing.tier || "FREE").trim().toUpperCase();
      const existingActive = existing.isActive !== false && tierRank(existingTier) > 0;
      const existingIsTrial = existing.isTrial === true || String(existing.source || "").toUpperCase() === "ADMIN_TRIAL_7D";
      const existingExpiry = Number(existing.expirationEpochMs || 0);

      // Cumulative renewal when extending an active non-trial paid subscription of same or higher tier
      const anchorMs = (
        existingActive &&
        !existingIsTrial &&
        existingExpiry > baseMs &&
        tierRank(existingTier) >= tierRank(voucherTier)
      ) ? existingExpiry : baseMs;

      const finalTier = (
        existingActive &&
        !existingIsTrial &&
        existingExpiry > baseMs &&
        tierRank(existingTier) > tierRank(voucherTier)
      ) ? existingTier : voucherTier;

      const finalExpiryMs = anchorMs + (durationMonths * 30 * dayMs);
      const resolvedEmail = String(existing.userEmail || userData.email || "").trim().toLowerCase();
      const resolvedCustomerName = String(
        existing.customerName || userData.ownerDisplayName || userData.displayName || (resellerName ? `وكيل: ${resellerName}` : "")
      ).trim();

      const payload = {
        tier: finalTier,
        isActive: true,
        expirationEpochMs: finalExpiryMs,
        customerName: resolvedCustomerName,
        userEmail: resolvedEmail,
        activatedBy: resellerName || String(after.issuedByResellerUid || "RESELLER"),
        source: "RESELLER_VOUCHER",
        voucherCode,
        isTrial: false,
        trialCount: Number(existing.trialCount || 0),
        lastTrialGrantedAtMs: Number(existing.lastTrialGrantedAtMs || 0),
        updatedAt: nowMs,
      };

      tx.set(subRef, payload, { merge: false });
      tx.set(mirrorRef, { ...payload, uid: usedByUid }, { merge: true });
    });

    logger.info("Synced redeemed activation voucher to cloud subscription", {
      voucherCode,
      usedByUid,
      voucherTier,
      durationMonths,
    });
  }
);

/**
 * 5) Fires whenever a reseller application is created OR re-submitted after rejection in
 * `reseller_applications/{applicantUid}` (transitioning into `status == "PENDING"`).
 * Writes an inbox notification for every Super Admin and sends an immediate FCM push.
 */
exports.onResellerApplicationCreated = onDocumentWritten(
  "reseller_applications/{applicantUid}",
  async (event) => {
    const beforeSnap = event.data && event.data.before;
    const afterSnap = event.data && event.data.after;
    if (!afterSnap || !afterSnap.exists) return;

    const before = beforeSnap && beforeSnap.exists ? (beforeSnap.data() || {}) : null;
    const after = afterSnap.data() || {};

    if (String(after.status || "").toUpperCase() !== "PENDING") return;
    if (before && String(before.status || "").toUpperCase() === "PENDING") return;

    const applicantUid = event.params.applicantUid;
    const isReapply = Boolean(before);

    const fullName = String(after.fullName || after.applicantEmail || "متقدم جديد").trim();
    const email = String(after.applicantEmail || "").trim();
    const location = [after.country, after.region].map((s) => String(s || "").trim()).filter(Boolean).join(" - ");
    const phone = String(after.phone || "").trim();

    const title = isReapply ? "إعادة تقديم طلب انضمام وكيل" : "طلب انضمام وكيل جديد";
    const body = `${fullName}${location ? ` (${location})` : ""}${phone ? ` • ${phone}` : ""}${email ? ` • ${email}` : ""}`;

    const adminUids = await resolveSuperAdminUids();
    if (!adminUids.length) {
      logger.warn("No Super Admin UIDs resolved for reseller_applications notification", { applicantUid });
      return;
    }

    const nowMs = Date.now();
    await Promise.all(
      adminUids.map(async (adminUid) => {
        const notifId = `reseller_app_${applicantUid}_${nowMs}`;
        try {
          await db
            .collection("users")
            .doc(adminUid)
            .collection("notifications")
            .doc(notifId)
            .set({
              id: notifId,
              recipientUid: adminUid,
              senderUid: applicantUid,
              networkId: adminUid,
              title,
              body,
              type: "SUBSCRIPTION_ALERT",
              isRead: false,
              deepLinkTarget: DEEP_LINK_ADMIN_SUBSCRIPTION_REQUESTS,
              referenceId: applicantUid,
              createdAtEpochMs: nowMs,
              createdAt: nowMs,
            }, { merge: true });
        } catch (err) {
          logger.warn("Failed writing reseller application notification", { adminUid, error: err.message });
        }

        await sendFcmToUser(adminUid, {
          title,
          body,
          deepLinkTarget: DEEP_LINK_ADMIN_SUBSCRIPTION_REQUESTS,
          referenceId: applicantUid,
          notificationId: notifId,
        });
      })
    );
  }
);

