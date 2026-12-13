window.addEventListener("load", () => {
  const apiBase = new URL("../api/v1/", document.baseURI);
  const csrfUrl = new URL("auth/csrf", apiBase);

  window.ui = SwaggerUIBundle({
    url: new URL("../openapi/openapi.yaml", document.baseURI).href,
    dom_id: "#swagger-ui",
    deepLinking: true,
    displayRequestDuration: true,
    persistAuthorization: false,
    validatorUrl: null,
    queryConfigEnabled: false,
    withCredentials: true,
    presets: [SwaggerUIBundle.presets.apis, SwaggerUIStandalonePreset],
    layout: "StandaloneLayout",
    requestInterceptor: async (request) => {
      const target = new URL(request.url, document.baseURI);
      const method = (request.method || "GET").toUpperCase();
      request.credentials = "same-origin";

      if (target.origin === apiBase.origin &&
          target.pathname.startsWith(apiBase.pathname) &&
          !["GET", "HEAD", "OPTIONS", "TRACE"].includes(method)) {
        const response = await fetch(csrfUrl, {
          credentials: "same-origin",
          cache: "no-store"
        });
        if (!response.ok) {
          throw new Error("Не удалось получить CSRF-токен: HTTP " + response.status);
        }
        const csrf = await response.json();
        if (csrf.headerName !== "X-CSRF-TOKEN" || typeof csrf.token !== "string") {
          throw new Error("Некорректный ответ получения CSRF-токена");
        }
        request.headers = request.headers || {};
        for (const name of Object.keys(request.headers)) {
          if (name.toLowerCase() === csrf.headerName.toLowerCase()) {
            delete request.headers[name];
          }
        }
        request.headers[csrf.headerName] = csrf.token;
      }
      return request;
    }
  });
});
