import { setupServer } from 'msw/node';
import { http, HttpResponse } from 'msw';

export const ME = {
  userId: 'u1', role: 'PATIENT', clinicId: 'c1', clinicName: 'CareRelay Demo Clinic', login: 'P001',
  profile: { patientId: 'p1', alias: 'P001' }, serverNow: '2027-06-10T10:00:00+05:30',
};

export const SPECIALTIES = [{ id: 's1', name: 'General Medicine', active: true }];
export const DOCTORS = [
  { id: 'd1', displayName: 'Dr Rao', specialtyId: 's1', specialty: 'General Medicine', location: 'Clinic A', durations: [30], active: true },
];

export const server = setupServer(
  http.get('/api/v1/me', () => HttpResponse.json(ME)),
  http.get('/api/v1/session/csrf', () => HttpResponse.json({ cookieName: 'XSRF-TOKEN', headerName: 'X-XSRF-TOKEN' })),
  http.get('/api/v1/specialties', () => HttpResponse.json(SPECIALTIES)),
  http.get('/api/v1/doctors', () => HttpResponse.json(DOCTORS)),
  http.get('/api/v1/inbox', () => HttpResponse.json({ items: [], unreadCount: 0, serverNow: ME.serverNow })),
  http.get('/api/v1/events', () => new HttpResponse(null, { status: 204 })),
);
