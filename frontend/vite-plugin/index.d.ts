import type { Plugin } from 'vite';

/**
 * Options of the OfficeCloud Vite plugin.
 */
export interface OfficeCloudOptions {
  /**
   * Name of the component: lower case letters, digits and hyphens, starting
   * with a letter. Defaults to the package name, such as acme-shop for
   * @acme/shop.
   */
  component?: string;

  /**
   * Whether paths without a file extension, such as /account/settings, return
   * /index.html, for the front end's own routes. Defaults to true.
   */
  routes?: boolean;

  /**
   * Sources the front end needs beyond its own origin, by directive, such as
   * { 'img-src': ['https://images.example.com'] }. Combined with what the back
   * end needs. The policy otherwise allows only the application's own origin.
   */
  contentSecurityPolicy?: Record<string, string[]>;

  /**
   * Records how the front end is used: pages, actions, how long a page took to
   * load, and errors, naming no one. Each is sent to the application's own back
   * end, by default at /api/alive, which writes it to its log. Defaults to on.
   * Give false to turn it off.
   */
  alive?: false | { path?: string };
}

/** Format of a component definition, as OfficeCloud reads it. */
export declare const FORMAT: string;

/** Version of the format written. */
export declare const VERSION: number;

/** Where the built bundle carries its definition, under the output folder. */
export declare const DEFINITION_PATH: string;

/** AWS managed cache policy CachingOptimized. */
export declare const CACHING_OPTIMIZED: string;

/** Code of the CloudFront Function serving the front end's own routes. */
export declare const ROUTES_CODE: string;

/** Makes a logical id from a name, as OfficeCloud does in Java. */
export declare function logicalId(prefix: string, name: string): string;

/** Obtains a component name from a package name. */
export declare function componentName(packageName: string): string;

/** Describes the front end, as its definition. */
export declare function describe(
  component: string,
  options: { routes: boolean; contentSecurityPolicy: Record<string, string[]> }
): Record<string, unknown>;

/**
 * Describes the front end's infrastructure for OfficeCloud while Vite builds
 * it, writing its definition into the built bundle.
 */
export default function officecloud(options?: OfficeCloudOptions): Plugin;
