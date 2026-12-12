/**
 * Serveur local sans dépendances npm (test émulateur → 10.0.2.2:8090)
 */
const http = require("http");
const fs = require("fs");
const path = require("path");
const crypto = require("crypto");

const PORT = process.env.PORT || 8090;
const DATA_DIR = process.env.DATA_DIR || path.join(__dirname, "data");
const ADMIN_KEY = process.env.ADMIN_API_KEY || "taxi-admin-change-me";
const ADMIN_USER = process.env.ADMIN_USER || "admin";
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD || "TaxiGroupe2026";
const adminSessions = new Map();
const DEMO_PHONE = "20000000";
const OTP_TTL_MS = 10 * 60 * 1000;

for (const f of ["users.json", "otps.json", "locations.json", "tokens.json", "catalog.json"]) {
  if (!fs.existsSync(DATA_DIR)) fs.mkdirSync(DATA_DIR, { recursive: true });
  const p = path.join(DATA_DIR, f);
  if (!fs.existsSync(p)) {
    fs.writeFileSync(p, JSON.stringify(f === "catalog.json" ? { cities: [], regions: [], routes: [] } : [], null, 2));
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
function uuid() {
  return crypto.randomUUID();
}
function publicUser(u) {
  return {
    id: u.id,
    name: u.name,
    username: u.username,
    phone: u.phone,
    role: u.role,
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

function ensureDemoUser(users) {
  let user = users.find((u) => u.phone === DEMO_PHONE || u.username === "khaled");
  if (!user) {
    user = {
      id: uuid(),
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

function send(res, code, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(code, {
    "Content-Type": "application/json",
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Headers": "Content-Type, Authorization, X-Admin-Key",
    "Access-Control-Allow-Methods": "GET,POST,PUT,DELETE,OPTIONS"
  });
  res.end(body);
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    let data = "";
    req.on("data", (c) => {
      data += c;
      if (data.length > 2e6) reject(new Error("body too large"));
    });
    req.on("end", () => {
      try {
        resolve(data ? JSON.parse(data) : {});
      } catch (e) {
        reject(e);
      }
    });
  });
}

function authUser(req) {
  const h = req.headers.authorization || "";
  const token = h.startsWith("Bearer ") ? h.slice(7) : "";
  if (!token) return null;
  const row = readJson("tokens.json").find((t) => t.token === token);
  if (!row) return null;
  const user = readJson("users.json").find((u) => u.id === row.userId) || null;
  if (user?.banned) return null;
  return user;
}

function isAdmin(req) {
  const key = req.headers["x-admin-key"] || "";
  return key === ADMIN_KEY || adminSessions.has(key);
}

const server = http.createServer(async (req, res) => {
  try {
    if (req.method === "OPTIONS") return send(res, 200, { ok: true });
    const url = new URL(req.url, `http://127.0.0.1:${PORT}`);
    const p = url.pathname;

    if (req.method === "GET" && p === "/api/health") {
      return send(res, 200, { ok: true, service: "taxi-groupe-api-local" });
    }

    if (req.method === "POST" && p === "/api/admin/login") {
      const body = await readBody(req);
      const username = String(body.username || "").trim();
      const password = String(body.password || "");
      if (username !== ADMIN_USER || password !== ADMIN_PASSWORD) {
        return send(res, 401, { error: "Identifiants incorrects" });
      }
      const token = crypto.randomBytes(24).toString("hex");
      adminSessions.set(token, { username, at: Date.now() });
      return send(res, 200, { ok: true, username, token });
    }

    if (req.method === "POST" && p === "/api/auth/register") {
      const body = await readBody(req);
      const name = String(body.name || "").trim();
      const username = String(body.username || "").trim().toLowerCase();
      const phone = normalizePhone(body.phone);
      const password = String(body.password || "");
      const role = body.role === "driver" ? "driver" : "user";
      if (name.length < 2) return send(res, 400, { error: "Nom requis" });
      if (username.length < 3) return send(res, 400, { error: "Username (min 3)" });
      if (phone.length < 8) return send(res, 400, { error: "Numéro invalide" });
      if (password.length < 4) return send(res, 400, { error: "Mot de passe (min 4)" });

      const users = readJson("users.json");
      if (users.find((u) => u.username === username)) {
        return send(res, 409, { error: "Username déjà pris" });
      }
      if (users.find((u) => u.phone === phone)) {
        return send(res, 409, { error: "Téléphone déjà utilisé" });
      }
      const demo = phone === DEMO_PHONE || username === "khaled";
      const user = {
        id: uuid(),
        name,
        username,
        phone,
        role,
        demo,
        passwordHash: hashPassword(password),
        createdAt: new Date().toISOString(),
        lastSeenAt: new Date().toISOString()
      };
      users.push(user);
      writeJson("users.json", users);
      const token = issueToken(user);
      return send(res, 200, { ok: true, token, user: publicUser(user) });
    }

    if (req.method === "POST" && p === "/api/auth/login") {
      const body = await readBody(req);
      const username = String(body.username || "").trim().toLowerCase();
      const password = String(body.password || "");
      if (!username || !password) return send(res, 400, { error: "Username et mot de passe requis" });

      const users = readJson("users.json");
      ensureDemoUser(users);
      const list = readJson("users.json");
      const user = list.find((u) => u.username === username);
      if (!user || !verifyPassword(password, user.passwordHash)) {
        return send(res, 401, { error: "Identifiants incorrects" });
      }
      if (user.banned) {
        return send(res, 403, {
          error: user.banReason || "Compte banni par l’administrateur",
          banned: true
        });
      }
      user.lastSeenAt = new Date().toISOString();
      writeJson("users.json", list);
      const token = issueToken(user);
      return send(res, 200, { ok: true, token, user: publicUser(user) });
    }

    if (req.method === "POST" && p === "/api/auth/request-otp") {
      const body = await readBody(req);
      const name = String(body.name || "").trim();
      const username = String(body.username || "").trim().toLowerCase();
      const phone = normalizePhone(body.phone);
      const role = body.role === "driver" ? "driver" : "user";
      if (!name || name.length < 2) return send(res, 400, { error: "Nom requis" });
      if (!username || username.length < 3) return send(res, 400, { error: "Username (min 3)" });
      if (!phone || phone.length < 8) return send(res, 400, { error: "Numéro invalide" });

      const users = readJson("users.json");
      if (users.find((u) => u.username === username && u.phone !== phone)) {
        return send(res, 409, { error: "Username déjà pris" });
      }

      if (phone === DEMO_PHONE) {
        let user = users.find((u) => u.phone === phone);
        if (!user) {
          user = { id: uuid(), name, username, phone, role, demo: true, createdAt: new Date().toISOString() };
          users.push(user);
          writeJson("users.json", users);
        }
        return send(res, 200, { ok: true, demo: true, skipOtp: true, message: "Compte test" });
      }

      const code = String(Math.floor(100000 + Math.random() * 900000));
      const otps = readJson("otps.json").filter((o) => Date.now() - o.at < OTP_TTL_MS);
      otps.push({ phone, code, name, username, role, at: Date.now() });
      writeJson("otps.json", otps);
      console.log(`[OTP local] ${phone} → ${code}`);
      return send(res, 200, {
        ok: true,
        demo: false,
        skipOtp: false,
        channel: "console",
        message: `Code local (console): ${code}`
      });
    }

    if (req.method === "POST" && p === "/api/auth/verify") {
      const body = await readBody(req);
      const phone = normalizePhone(body.phone);
      const code = String(body.code || "").trim();
      const name = String(body.name || "").trim();
      const username = String(body.username || "").trim().toLowerCase();
      const role = body.role === "driver" ? "driver" : "user";
      const users = readJson("users.json");

      if (phone === DEMO_PHONE) {
        let user = users.find((u) => u.phone === phone);
        if (!user) {
          user = {
            id: uuid(),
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
        return send(res, 200, { ok: true, token, user: publicUser(user) });
      }

      const otps = readJson("otps.json");
      const match = otps.find((o) => o.phone === phone && o.code === code && Date.now() - o.at < OTP_TTL_MS);
      if (!match) return send(res, 400, { error: "Code invalide ou expiré" });

      let user = users.find((u) => u.phone === phone);
      if (!user) {
        user = {
          id: uuid(),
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
      writeJson("otps.json", otps.filter((o) => o.phone !== phone));
      const token = crypto.randomBytes(24).toString("hex");
      const tokens = readJson("tokens.json").filter((t) => t.userId !== user.id);
      tokens.push({ token, userId: user.id, at: Date.now() });
      writeJson("tokens.json", tokens);
      return send(res, 200, { ok: true, token, user: publicUser(user) });
    }

    if (req.method === "GET" && p === "/api/me") {
      const user = authUser(req);
      if (!user) return send(res, 401, { error: "session invalide" });
      return send(res, 200, { user: publicUser(user) });
    }

    if (req.method === "POST" && p === "/api/me/location") {
      const user = authUser(req);
      if (!user) return send(res, 401, { error: "session invalide" });
      const body = await readBody(req);
      const lat = Number(body.lat);
      const lng = Number(body.lng);
      if (!Number.isFinite(lat) || !Number.isFinite(lng)) return send(res, 400, { error: "lat/lng invalides" });
      const locations = readJson("locations.json");
      locations.push({ id: uuid(), userId: user.id, lat, lng, at: new Date().toISOString() });
      const mine = locations.filter((l) => l.userId === user.id).slice(-500);
      const others = locations.filter((l) => l.userId !== user.id);
      writeJson("locations.json", others.concat(mine));
      return send(res, 200, { ok: true });
    }

    if (req.method === "GET" && p === "/api/me/locations") {
      const user = authUser(req);
      if (!user) return send(res, 401, { error: "session invalide" });
      const locations = readJson("locations.json").filter((l) => l.userId === user.id).slice(-200).reverse();
      return send(res, 200, { locations });
    }

    if (req.method === "GET" && p === "/api/admin/users") {
      if (!isAdmin(req)) return send(res, 401, { error: "admin key invalide" });
      const locations = readJson("locations.json");
      const users = readJson("users.json").map((u) => ({
        ...publicUser(u),
        locationCount: locations.filter((l) => l.userId === u.id).length
      }));
      return send(res, 200, { users });
    }

    const userDetail = p.match(/^\/api\/admin\/users\/([^/]+)$/);
    if (req.method === "GET" && userDetail) {
      if (!isAdmin(req)) return send(res, 401, { error: "admin key invalide" });
      const user = readJson("users.json").find((u) => u.id === userDetail[1]);
      if (!user) return send(res, 404, { error: "Utilisateur introuvable" });
      const locations = readJson("locations.json")
        .filter((l) => l.userId === user.id)
        .slice(-500)
        .reverse();
      return send(res, 200, {
        user: { ...publicUser(user), locationCount: locations.length },
        locations
      });
    }

    const userBan = p.match(/^\/api\/admin\/users\/([^/]+)\/ban$/);
    if (req.method === "POST" && userBan) {
      if (!isAdmin(req)) return send(res, 401, { error: "admin key invalide" });
      const body = await readBody(req);
      const users = readJson("users.json");
      const user = users.find((u) => u.id === userBan[1]);
      if (!user) return send(res, 404, { error: "Utilisateur introuvable" });
      if (user.demo) return send(res, 400, { error: "Impossible de bannir le compte système" });
      const banned = body.banned !== false && body.banned !== "false";
      user.banned = banned;
      if (banned) {
        user.bannedAt = new Date().toISOString();
        user.banReason = String(body.reason || "Compte banni par l’administrateur").trim();
        revokeUserTokens(user.id);
      } else {
        user.bannedAt = null;
        user.banReason = null;
      }
      writeJson("users.json", users);
      return send(res, 200, { ok: true, user: publicUser(user) });
    }

    const userLoc = p.match(/^\/api\/admin\/users\/([^/]+)\/locations$/);
    if (req.method === "GET" && userLoc) {
      if (!isAdmin(req)) return send(res, 401, { error: "admin key invalide" });
      const locations = readJson("locations.json")
        .filter((l) => l.userId === userLoc[1])
        .slice(-500)
        .reverse();
      return send(res, 200, { locations });
    }

    const userDel = p.match(/^\/api\/admin\/users\/([^/]+)$/);
    if (req.method === "DELETE" && userDel) {
      if (!isAdmin(req)) return send(res, 401, { error: "admin key invalide" });
      writeJson(
        "users.json",
        readJson("users.json").filter((u) => u.id !== userDel[1])
      );
      revokeUserTokens(userDel[1]);
      writeJson(
        "locations.json",
        readJson("locations.json").filter((l) => l.userId !== userDel[1])
      );
      return send(res, 200, { ok: true });
    }

    if (req.method === "GET" && p === "/api/admin/otps") {
      if (!isAdmin(req)) return send(res, 401, { error: "admin key invalide" });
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
      return send(res, 200, { otps });
    }

    send(res, 404, { error: "not found" });
  } catch (e) {
    send(res, 500, { error: e.message || "erreur" });
  }
});

server.listen(PORT, "0.0.0.0", () => {
  console.log(`taxi-groupe-api-local on 0.0.0.0:${PORT}`);
});
