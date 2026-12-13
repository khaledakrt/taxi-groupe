/**
 * Taxi Groupe API — users, OTP, locations, catalog
 * Port 8090 (nginx /api → proxy). SMS: log + panneau admin tant que Twilio non configuré.
 */
const express = require("express");
const cors = require("cors");
const fs = require("fs");
const path = require("path");
const crypto = require("crypto");
const { v4: uuidv4 } = require("uuid");

const PORT = process.env.PORT || 8090;
const DATA_DIR = process.env.DATA_DIR || path.join(__dirname, "data");
const DEMO_PHONE = "20000000";
const OTP_TTL_MS = 10 * 60 * 1000;
const ADMIN_KEY = process.env.ADMIN_API_KEY || "taxi-admin-change-me";
const ADMIN_USER = process.env.ADMIN_USER || "admin";
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD || "TaxiGroupe2026";
const adminSessions = new Map(); // token -> { username, at }

for (const f of ["users.json", "otps.json", "locations.json", "tokens.json", "catalog.json"]) {
  const p = path.join(DATA_DIR, f);
  if (!fs.existsSync(DATA_DIR)) fs.mkdirSync(DATA_DIR, { recursive: true });
  if (!fs.existsSync(p)) {
    const empty = f === "catalog.json" ? { cities: [], regions: [], routes: [] } : [];
    fs.writeFileSync(p, JSON.stringify(empty, null, 2));
  }
}

function readJson(name) {
  return JSON.parse(fs.readFileSync(path.join(DATA_DIR, name), "utf8"));
}
function writeJson(name, data) {
  fs.writeFileSync(path.join(DATA_DIR, name), JSON.stringify(data, null, 2));
}

function normalizePhone(raw) {
  return String(raw || "").replace(/\D/g, "").replace(/^216/, "");
}

function isDemoPhone(phone) {
  return normalizePhone(phone) === DEMO_PHONE;
}

function publicUser(u) {
  const driverStatus =
    u.driverStatus ||
    (u.role === "driver" ? "approved" : "none");
  return {
    id: u.id,
    name: u.name,
    username: u.username,
    phone: u.phone,
    role: u.role === "driver" && driverStatus !== "approved" ? "user" : u.role,
    requestedDriver: driverStatus === "pending" || u.role === "driver",
    driverStatus,
    phoneVerified: u.phoneVerified !== false,
    demo: !!u.demo,
    banned: !!u.banned,
    bannedAt: u.bannedAt || null,
    banReason: u.banReason || null,
    createdAt: u.createdAt,
    lastSeenAt: u.lastSeenAt || null,
    lastLat: Number.isFinite(u.lastLat) ? u.lastLat : null,
    lastLng: Number.isFinite(u.lastLng) ? u.lastLng : null
  };
}

function revokeUserTokens(userId) {
  writeJson(
    "tokens.json",
    readJson("tokens.json").filter((t) => t.userId !== userId)
  );
}

function hashPassword(password) {
  const salt = crypto.randomBytes(16).toString("hex");
  const hash = crypto.scryptSync(String(password), salt, 64).toString("hex");
  return `${salt}:${hash}`;
}

function verifyPassword(password, stored) {
  if (!stored || !String(stored).includes(":")) return false;
  const [salt, hash] = String(stored).split(":");
  const next = crypto.scryptSync(String(password), salt, 64).toString("hex");
  try {
    return crypto.timingSafeEqual(Buffer.from(hash, "hex"), Buffer.from(next, "hex"));
  } catch {
    return false;
  }
}

function issueToken(user) {
  const token = crypto.randomBytes(24).toString("hex");
  const tokens = readJson("tokens.json").filter((t) => t.userId !== user.id);
  tokens.push({ token, userId: user.id, at: Date.now() });
  writeJson("tokens.json", tokens);
  return token;
}

function ensureDemoUser() {
  const users = readJson("users.json");
  let user = users.find((u) => u.phone === DEMO_PHONE || u.username === "khaled");
  if (!user) {
    user = {
      id: uuidv4(),
      name: "khaled",
      username: "khaled",
      phone: DEMO_PHONE,
      role: "user",
      demo: true,
      passwordHash: hashPassword("20000000"),
      createdAt: new Date().toISOString()
    };
    users.push(user);
    writeJson("users.json", users);
  } else if (!user.passwordHash) {
    user.passwordHash = hashPassword("20000000");
    user.demo = true;
    writeJson("users.json", users);
  }
  return user;
}

function smsConfigured() {
  return !!(process.env.TWILIO_SID && process.env.TWILIO_TOKEN && process.env.TWILIO_FROM);
}

async function sendSms(phone, code) {
  const to = phone.startsWith("+") ? phone : `+216${phone}`;
  if (smsConfigured()) {
    const body = new URLSearchParams({
      To: to,
      From: process.env.TWILIO_FROM,
      Body: `Taxi Groupe TN — code: ${code}`
    });
    const auth = Buffer.from(`${process.env.TWILIO_SID}:${process.env.TWILIO_TOKEN}`).toString("base64");
    const res = await fetch(
      `https://api.twilio.com/2010-04-01/Accounts/${process.env.TWILIO_SID}/Messages.json`,
      { method: "POST", headers: { Authorization: `Basic ${auth}`, "Content-Type": "application/x-www-form-urlencoded" }, body }
    );
    const text = await res.text();
    if (!res.ok) {
      console.error(`[SMS] Twilio ${res.status} ${text}`);
      throw new Error("Envoi SMS échoué");
    }
    console.log(`[SMS] envoyé ${to}`);
    return { channel: "twilio" };
  }
  console.log(`[OTP] ${to} → ${code} (Twilio non configuré)`);
  return { channel: "admin_panel" };
}

const app = express();
app.use(cors());
app.use(express.json({ limit: "2mb" }));

function authUser(req, res, next) {
  const h = req.headers.authorization || "";
  const token = h.startsWith("Bearer ") ? h.slice(7) : "";
  if (!token) return res.status(401).json({ error: "token manquant" });
  const tokens = readJson("tokens.json");
  const row = tokens.find((t) => t.token === token);
  if (!row) return res.status(401).json({ error: "session invalide" });
  const users = readJson("users.json");
  const user = users.find((u) => u.id === row.userId);
  if (!user) return res.status(401).json({ error: "user introuvable" });
  if (user.banned) {
    return res.status(403).json({ error: "Compte banni", banned: true });
  }
  req.user = user;
  req.token = token;
  next();
}

function authAdmin(req, res, next) {
  const key = req.headers["x-admin-key"] || req.query.key;
  if (key === ADMIN_KEY) return next();
  const sess = adminSessions.get(key);
  if (sess) return next();
  return res.status(401).json({ error: "admin key invalide" });
}

app.get("/api/health", (_req, res) =>
  res.json({ ok: true, service: "taxi-groupe-api", sms: smsConfigured() })
);

/** Login admin (user + password) → token session */
app.post("/api/admin/login", (req, res) => {
  const username = String(req.body?.username || "").trim();
  const password = String(req.body?.password || "");
  if (username !== ADMIN_USER || password !== ADMIN_PASSWORD) {
    return res.status(401).json({ error: "Identifiants incorrects" });
  }
  const token = crypto.randomBytes(24).toString("hex");
  adminSessions.set(token, { username, at: Date.now() });
  res.json({ ok: true, username, token });
});

/** Créer un compte (username + mot de passe). */
app.post("/api/auth/register", (req, res) => {
  try {
    const name = String(req.body.name || "").trim();
    const username = String(req.body.username || "").trim().toLowerCase();
    const phone = normalizePhone(req.body.phone);
    const password = String(req.body.password || "");
    const wantsDriver = req.body.role === "driver";
    const otp = String(req.body.otp || "").trim();
    if (name.length < 2) return res.status(400).json({ error: "Nom requis" });
    if (username.length < 3) return res.status(400).json({ error: "Username (min 3)" });
    if (phone.length < 8) return res.status(400).json({ error: "Numéro invalide" });
    if (password.length < 4) return res.status(400).json({ error: "Mot de passe (min 4)" });

    const users = readJson("users.json");
    if (users.find((u) => u.username === username)) {
      return res.status(409).json({ error: "Username déjà pris" });
    }
    if (users.find((u) => u.phone === phone)) {
      return res.status(409).json({ error: "Téléphone déjà utilisé" });
    }
    const demo = isDemoPhone(phone) || username === "khaled";
    if (!demo) {
      const otps = readJson("otps.json");
      const match = otps.find(
        (o) => o.phone === phone && o.code === otp && Date.now() - o.at < OTP_TTL_MS
      );
      if (!match) {
        return res.status(400).json({ error: "Code OTP invalide ou expiré" });
      }
      writeJson(
        "otps.json",
        otps.filter((o) => o.phone !== phone)
      );
    }
    const user = {
      id: uuidv4(),
      name,
      username,
      phone,
      role: "user",
      driverStatus: wantsDriver ? "pending" : "none",
      phoneVerified: true,
      demo,
      passwordHash: hashPassword(password),
      createdAt: new Date().toISOString(),
      lastSeenAt: new Date().toISOString()
    };
    users.push(user);
    writeJson("users.json", users);
    const token = issueToken(user);
    res.json({ ok: true, token, user: publicUser(user) });
  } catch (e) {
    res.status(500).json({ error: e.message || "erreur" });
  }
});

/** Connexion username + mot de passe. */
app.post("/api/auth/login", (req, res) => {
  try {
    const username = String(req.body.username || "").trim().toLowerCase();
    const password = String(req.body.password || "");
    if (!username || !password) {
      return res.status(400).json({ error: "Username et mot de passe requis" });
    }
    ensureDemoUser();
    const users = readJson("users.json");
    const user = users.find((u) => u.username === username);
    if (!user || !verifyPassword(password, user.passwordHash)) {
      return res.status(401).json({ error: "Identifiants incorrects" });
    }
    if (user.banned) {
      return res.status(403).json({
        error: user.banReason || "Compte banni par l’administrateur",
        banned: true
      });
    }
    user.lastSeenAt = new Date().toISOString();
    writeJson("users.json", users);
    const token = issueToken(user);
    res.json({ ok: true, token, user: publicUser(user) });
  } catch (e) {
    res.status(500).json({ error: e.message || "erreur" });
  }
});

/** Inscription / login : envoie un code SMS (sauf compte démo khaled). */
app.post("/api/auth/request-otp", async (req, res) => {
  try {
    const name = String(req.body.name || "").trim();
    const username = String(req.body.username || "").trim().toLowerCase();
    const phone = normalizePhone(req.body.phone);
    const role = req.body.role === "driver" ? "driver" : "user";

    if (!name || name.length < 2) return res.status(400).json({ error: "Nom requis" });
    if (!username || username.length < 3) return res.status(400).json({ error: "Username (min 3)" });
    if (!phone || phone.length < 8) return res.status(400).json({ error: "Numéro invalide" });

    const users = readJson("users.json");
    const byUser = users.find((u) => u.username === username && u.phone !== phone);
    if (byUser) return res.status(409).json({ error: "Username déjà pris" });

    if (isDemoPhone(phone)) {
      let user = users.find((u) => u.phone === phone);
      if (!user) {
        user = {
          id: uuidv4(),
          name: name || "khaled",
          username: username || "khaled",
          phone,
          role,
          demo: true,
          createdAt: new Date().toISOString()
        };
        users.push(user);
        writeJson("users.json", users);
      } else {
        user.name = name;
        user.username = username;
        user.role = role;
        writeJson("users.json", users);
      }
      return res.json({
        ok: true,
        demo: true,
        skipOtp: true,
        message: "Compte test khaled — pas de SMS"
      });
    }

    const code = String(Math.floor(100000 + Math.random() * 900000));
    const otps = readJson("otps.json").filter((o) => Date.now() - o.at < OTP_TTL_MS);
    otps.push({
      phone,
      code,
      name,
      username,
      role,
      at: Date.now()
    });
    writeJson("otps.json", otps);

    const sms = await sendSms(phone, code);
    res.json({
      ok: true,
      demo: false,
      skipOtp: false,
      channel: sms.channel,
      // Tant que Twilio n’est pas branché, le code est renvoyé pour confirmer le compte
      code: sms.channel === "twilio" ? undefined : code,
      message: sms.channel === "twilio"
        ? "Code envoyé par SMS"
        : `Code de confirmation : ${code}`
    });
  } catch (e) {
    res.status(500).json({ error: e.message || "erreur" });
  }
});

/** Vérifie le code et crée la session. */
app.post("/api/auth/verify", (req, res) => {
  const phone = normalizePhone(req.body.phone);
  const code = String(req.body.code || "").trim();
  const name = String(req.body.name || "").trim();
  const username = String(req.body.username || "").trim().toLowerCase();
  const role = req.body.role === "driver" ? "driver" : "user";

  if (!phone) return res.status(400).json({ error: "Téléphone requis" });

  const users = readJson("users.json");

  if (isDemoPhone(phone)) {
    let user = users.find((u) => u.phone === phone);
    if (!user) {
      user = {
        id: uuidv4(),
        name: name || "khaled",
        username: username || "khaled",
        phone,
        role,
        demo: true,
        createdAt: new Date().toISOString()
      };
      users.push(user);
    } else {
      user.name = name || user.name;
      user.username = username || user.username;
      user.role = role;
      user.demo = true;
    }
    user.lastSeenAt = new Date().toISOString();
    writeJson("users.json", users);
    const token = crypto.randomBytes(24).toString("hex");
    const tokens = readJson("tokens.json").filter((t) => t.userId !== user.id);
    tokens.push({ token, userId: user.id, at: Date.now() });
    writeJson("tokens.json", tokens);
    return res.json({ ok: true, token, user: publicUser(user) });
  }

  const otps = readJson("otps.json");
  const match = otps.find(
    (o) => o.phone === phone && o.code === code && Date.now() - o.at < OTP_TTL_MS
  );
  if (!match) return res.status(400).json({ error: "Code invalide ou expiré" });

  let user = users.find((u) => u.phone === phone);
  if (!user) {
    const taken = users.find((u) => u.username === (username || match.username));
    if (taken) return res.status(409).json({ error: "Username déjà pris" });
    user = {
      id: uuidv4(),
      name: name || match.name,
      username: username || match.username,
      phone,
      role: role || match.role,
      demo: false,
      createdAt: new Date().toISOString()
    };
    users.push(user);
  } else {
    user.name = name || match.name || user.name;
    user.username = username || match.username || user.username;
    user.role = role || match.role || user.role;
  }
  user.lastSeenAt = new Date().toISOString();
  writeJson("users.json", users);
  writeJson(
    "otps.json",
    otps.filter((o) => o.phone !== phone)
  );

  const token = crypto.randomBytes(24).toString("hex");
  const tokens = readJson("tokens.json").filter((t) => t.userId !== user.id);
  tokens.push({ token, userId: user.id, at: Date.now() });
  writeJson("tokens.json", tokens);
  res.json({ ok: true, token, user: publicUser(user) });
});

app.get("/api/me", authUser, (req, res) => {
  res.json({ user: publicUser(req.user) });
});

app.post("/api/me/location", authUser, (req, res) => {
  const lat = Number(req.body.lat);
  const lng = Number(req.body.lng);
  if (!Number.isFinite(lat) || !Number.isFinite(lng)) {
    return res.status(400).json({ error: "lat/lng invalides" });
  }
  const locations = readJson("locations.json");
  locations.push({
    id: uuidv4(),
    userId: req.user.id,
    lat,
    lng,
    at: new Date().toISOString()
  });
  // garder 500 points max / user
  const mine = locations.filter((l) => l.userId === req.user.id);
  const others = locations.filter((l) => l.userId !== req.user.id);
  const trimmed = mine.slice(-500);
  writeJson("locations.json", others.concat(trimmed));

  const users = readJson("users.json");
  const u = users.find((x) => x.id === req.user.id);
  if (u) {
    u.lastSeenAt = new Date().toISOString();
    u.lastLat = lat;
    u.lastLng = lng;
    writeJson("users.json", users);
  }
  res.json({ ok: true });
});

app.get("/api/me/locations", authUser, (req, res) => {
  const locations = readJson("locations.json")
    .filter((l) => l.userId === req.user.id)
    .slice(-200)
    .reverse();
  res.json({ locations });
});

app.get("/api/admin/users", authAdmin, (_req, res) => {
  const locations = readJson("locations.json");
  const users = readJson("users.json").map((u) => ({
    ...publicUser(u),
    locationCount: locations.filter((l) => l.userId === u.id).length
  }));
  res.json({ users });
});

app.get("/api/admin/users/:id", authAdmin, (req, res) => {
  const user = readJson("users.json").find((u) => u.id === req.params.id);
  if (!user) return res.status(404).json({ error: "Utilisateur introuvable" });
  const locations = readJson("locations.json")
    .filter((l) => l.userId === user.id)
    .slice(-500)
    .reverse();
  res.json({
    user: {
      ...publicUser(user),
      locationCount: locations.length
    },
    locations
  });
});

app.post("/api/admin/users/:id/ban", authAdmin, (req, res) => {
  const users = readJson("users.json");
  const user = users.find((u) => u.id === req.params.id);
  if (!user) return res.status(404).json({ error: "Utilisateur introuvable" });
  if (user.demo) {
    return res.status(400).json({ error: "Impossible de bannir le compte système" });
  }
  const banned = req.body?.banned !== false && req.body?.banned !== "false";
  user.banned = banned;
  if (banned) {
    user.bannedAt = new Date().toISOString();
    user.banReason = String(req.body?.reason || "Compte banni par l’administrateur").trim();
    revokeUserTokens(user.id);
  } else {
    user.bannedAt = null;
    user.banReason = null;
  }
  writeJson("users.json", users);
  res.json({ ok: true, user: publicUser(user) });
});

app.post("/api/admin/users/:id/driver", authAdmin, (req, res) => {
  const users = readJson("users.json");
  const user = users.find((u) => u.id === req.params.id);
  if (!user) return res.status(404).json({ error: "Utilisateur introuvable" });
  const approved = req.body?.approved !== false && req.body?.approved !== "false";
  if (approved) {
    user.role = "driver";
    user.driverStatus = "approved";
  } else {
    user.role = "user";
    user.driverStatus = "rejected";
  }
  writeJson("users.json", users);
  res.json({ ok: true, user: publicUser(user) });
});

app.get("/api/admin/otps", authAdmin, (_req, res) => {
  const otps = readJson("otps.json")
    .filter((o) => Date.now() - o.at < OTP_TTL_MS)
    .map((o) => ({
      phone: o.phone,
      code: o.code,
      name: o.name,
      username: o.username,
      at: new Date(o.at).toISOString(),
      expiresInSec: Math.round((OTP_TTL_MS - (Date.now() - o.at)) / 1000)
    }));
  res.json({
    otps,
    smsConfigured: smsConfigured(),
    note: smsConfigured()
      ? "SMS Twilio actif"
      : "SMS inactif — crée un compte Twilio puis mets TWILIO_SID / TWILIO_TOKEN / TWILIO_FROM dans /var/www/taxi-groupe/server/.env"
  });
});

app.get("/api/admin/users/:id/locations", authAdmin, (req, res) => {
  const locations = readJson("locations.json")
    .filter((l) => l.userId === req.params.id)
    .slice(-500)
    .reverse();
  res.json({ locations });
});

app.delete("/api/admin/users/:id", authAdmin, (req, res) => {
  const users = readJson("users.json").filter((u) => u.id !== req.params.id);
  writeJson("users.json", users);
  revokeUserTokens(req.params.id);
  writeJson(
    "locations.json",
    readJson("locations.json").filter((l) => l.userId !== req.params.id)
  );
  res.json({ ok: true });
});

app.get("/api/catalog", (_req, res) => {
  res.json(readJson("catalog.json"));
});

app.put("/api/catalog", authAdmin, (req, res) => {
  if (!req.body || typeof req.body !== "object") {
    return res.status(400).json({ error: "catalog JSON requis" });
  }
  writeJson("catalog.json", req.body);
  res.json({ ok: true });
});

app.listen(PORT, "127.0.0.1", () => {
  console.log(`taxi-groupe-api on 127.0.0.1:${PORT}`);
});
