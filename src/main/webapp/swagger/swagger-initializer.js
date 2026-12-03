// Swagger UI do Asklep. O documento vem de /api/docs/openapi.json, gerado do routes.json.
// Mesma origem da API: o cookie de sessão vai sozinho. Para os POST, busca o token CSRF
// em /api/auth/session e o envia no cabeçalho X-CSRF-Token (renovando após o login).
(function () {
  var base = location.pathname.replace(/\/swagger\/?(index\.html)?$/, '');
  var csrf = null;

  function loadCsrf() {
    return fetch(base + '/api/auth/session', { credentials: 'same-origin', headers: { Accept: 'application/json' } })
      .then(function (r) { return r.json(); })
      .then(function (j) { csrf = j && j.data ? j.data.csrf : null; return csrf; })
      .catch(function () { return null; });
  }

  window.onload = function () {
    loadCsrf();
    window.ui = SwaggerUIBundle({
      url: base + '/api/docs/openapi.json',
      dom_id: '#swagger-ui',
      deepLinking: true,
      docExpansion: 'none',
      filter: true,
      tryItOutEnabled: false,
      persistAuthorization: false,
      withCredentials: true,
      requestInterceptor: function (req) {
        req.credentials = 'same-origin';
        req.headers['X-Requested-With'] = 'XMLHttpRequest';
        if (req.method && req.method.toUpperCase() !== 'GET' && csrf) {
          req.headers['X-CSRF-Token'] = csrf;
        }
        return req;
      },
      responseInterceptor: function (res) {
        // login, logout e troca de senha giram o token: busca o novo
        if (/\/api\/auth\/(login|logout|change-password)/.test(res.url) || res.status === 403) {
          loadCsrf();
        }
        return res;
      }
    });
  };
})();