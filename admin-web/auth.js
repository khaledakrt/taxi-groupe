/**
 * Auth admin — session dans sessionStorage.
 * Identifiants par défaut (changeables côté serveur) : admin / TaxiGroupe2026
 */
(function (global) {
  const SESSION_KEY = "taxi_admin_session_v1";
  // Port 5500 = serveur Python local → API sur 8090
  const API_BASE = location.port === "5500" ? "http://127.0.0.1:8090/api" : "/api";

  // Fallback local si l’API n’est pas joignable (dev only)
  const LOCAL_USER = "admin";
  const LOCAL_PASS = "TaxiGroupe2026";

  function readSession() {
    try {
      return JSON.parse(sessionStorage.getItem(SESSION_KEY) || "null");
    } catch {
      return null;
    }
  }

  function writeSession(session) {
    sessionStorage.setItem(SESSION_KEY, JSON.stringify(session));
  }

  function clearSession() {
    sessionStorage.removeItem(SESSION_KEY);
    localStorage.removeItem("taxi_admin_api_key");
  }

  function isLoggedIn() {
    const s = readSession();
    if (!s?.token || !s?.username) return false;
    if (s.expiresAt && Date.now() > s.expiresAt) {
      clearSession();
      return false;
    }
    return true;
  }

  function getAdminKey() {
    return readSession()?.token || localStorage.getItem("taxi_admin_api_key") || "";
  }

  async function login(username, password) {
    if (!username || !password) throw new Error("Identifiant et mot de passe requis");

    try {
      const res = await fetch(`${API_BASE}/admin/login`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ username, password })
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(data.error || "Identifiants incorrects");
      writeSession({
        username: data.username || username,
        token: data.token,
        expiresAt: Date.now() + 12 * 60 * 60 * 1000
      });
      localStorage.setItem("taxi_admin_api_key", data.token);
      return data;
    } catch (e) {
      // Mode local sans API
      if (username === LOCAL_USER && password === LOCAL_PASS) {
        const token = "local-" + btoa(username + ":" + Date.now()).slice(0, 24);
        writeSession({
          username,
          token,
          expiresAt: Date.now() + 12 * 60 * 60 * 1000,
          local: true
        });
        localStorage.setItem("taxi_admin_api_key", token);
        return { username, token, local: true };
      }
      if (e.message && !String(e.message).includes("Failed to fetch") && !String(e.message).includes("NetworkError")) {
        throw e;
      }
      throw new Error("Identifiants incorrects ou serveur indisponible");
    }
  }

  function logout() {
    clearSession();
    location.replace("./login.html");
  }

  function requireAuth() {
    if (!isLoggedIn()) {
      location.replace("./login.html");
      return false;
    }
    return true;
  }

  global.TaxiAuth = {
    login,
    logout,
    isLoggedIn,
    requireAuth,
    getAdminKey,
    readSession
  };
})(window);
