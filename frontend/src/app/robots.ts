import type { MetadataRoute } from "next";
import { SITE } from "@/shared/site";

// Rooms aren't blocked here: a crawler has to open one to read its noindex.
export default function robots(): MetadataRoute.Robots {
  return {
    rules: { userAgent: "*", allow: "/", disallow: "/api/" },
    sitemap: `${SITE.url}/sitemap.xml`,
  };
}
