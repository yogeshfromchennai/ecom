// Dev-server proxy (npm start). Mirrors the routes in nginx.conf.
// Local ports: product 8081, cart 8082, order 8083, auth 8084.
//
// SEC-6 / OPS-11: X-Service-Token is for order-service only. Like nginx, the dev
// proxy removes it from browser requests to /api/products so a client cannot
// send it to product-service. Angular's dev server (Vite) calls
// configure(proxy, options) on each entry; the `on` option is not read.
module.exports = {
  '/api/products': {
    target: 'http://localhost:8081',
    pathRewrite: { '^/api': '' },
    configure: (proxy) => {
      proxy.on('proxyReq', (proxyReq) => proxyReq.removeHeader('X-Service-Token'));
    },
  },
  '/api/cart': { target: 'http://localhost:8082', pathRewrite: { '^/api': '' } },
  '/api/orders': { target: 'http://localhost:8083', pathRewrite: { '^/api': '' } },
  // REL-1: auth-service; /api/auth/x reaches it as /auth/x, as in nginx.conf.
  '/api/auth': { target: 'http://localhost:8084', pathRewrite: { '^/api': '' } },
};
