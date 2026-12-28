import { setupServer } from 'msw/node';
import { http, HttpResponse } from 'msw';

export const ME = {
  userId: 'u1', role: 'PATIENT', clinicId: 'c1', clinicName: 'Riverside Hospital', login: 'P001',
  profile: { patientId: 'p1', alias: 'P001' }, serverNow: '2027-06-10T10:00:00+05:30',
};

export const SPECIALTIES = [{ id: 's1', name: 'General Medicine', active: true, version: 0 }];
export const DOCTORS = [
  { id: 'd1', displayName: 'Dr Rao', specialtyId: 's1', specialty: 'General Medicine', locationId: 'l1', location: 'Clinic A',
    registrationNumber: 'MMC-1', hasSignIn: true,
    defaultDurationMinutes: 30, durations: [30], active: true, version: 0 },
];

export const server = setupServer(
  http.get('/api/v1/me', () => HttpResponse.json(ME)),
  http.get('/api/v1/session/csrf', () => HttpResponse.json({ cookieName: 'XSRF-TOKEN', headerName: 'X-XSRF-TOKEN' })),
  http.get('/api/v1/specialties', () => HttpResponse.json(SPECIALTIES)),
  http.get('/api/v1/slots/days', () => HttpResponse.json([{ date: '2027-06-14', free: 1 }, { date: '2027-06-15', free: 1 }])),
  http.get('/api/v1/doctors', () => HttpResponse.json(DOCTORS)),
  http.get('/api/v1/inbox', () => HttpResponse.json({ items: [], unreadCount: 0, serverNow: ME.serverNow })),
  http.get('/api/v1/public/config', () => HttpResponse.json({ patientApp: true, publicSearch: true })),
  http.get('/api/v1/public/cities', () => HttpResponse.json([])),
  http.get('/api/v1/public/search', () => HttpResponse.json({ clinics: [], doctors: [] })),
  http.get('/api/v1/slots/next', () => HttpResponse.json([])),
  http.get('/api/v1/waitlist', () => HttpResponse.json([])),
  http.get('/api/v1/visit-reports', () => HttpResponse.json([])),
  http.get('/api/v1/admin/vacancies', () => HttpResponse.json({ items: [], serverNow: ME.serverNow })),
  http.get('/api/v1/admin/whatsapp/chats', () => HttpResponse.json({ simulated: true, items: [] })),
  http.get('/api/v1/events', () => new HttpResponse(null, { status: 204 })),
);
