import type { MetadataRoute } from "next";
import { SITE } from "@/shared/site";

export default function sitemap(): MetadataRoute.Sitemap {
  return [{ url: SITE.url }];
}
