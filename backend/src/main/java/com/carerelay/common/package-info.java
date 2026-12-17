/**
 * Shared kernel: time, errors, audit, web and security plumbing used by every module. It is an OPEN module,
 * so its sub-packages may be used directly, and it must never depend on a business module.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Common (shared kernel)",
        type = org.springframework.modulith.ApplicationModule.Type.OPEN)
package com.carerelay.common;
