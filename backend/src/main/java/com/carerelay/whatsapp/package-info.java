/**
 * WhatsApp: outgoing messages, the provider adapters (simulated and Meta Cloud API), the signed webhook and the
 * replies. It uses the waiting list and the disruption module to act on a reply; they reach it only through the
 * {@code PatientMessenger} port.
 */
@org.springframework.modulith.ApplicationModule(displayName = "WhatsApp")
package com.carerelay.whatsapp;
