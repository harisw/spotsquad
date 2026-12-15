import type { NextConfig } from "next";

const nextConfig: NextConfig = {
  output: "standalone", // a server with only the files it needs, for a small image
  // Local dev only: in the cluster the Ingress sends /api to the backend before Next.js sees it.
  async rewrites() {
    return [{ source: "/api/:path*", destination: "http://localhost:8080/api/:path*" }]
  },
};

export default nextConfig;
