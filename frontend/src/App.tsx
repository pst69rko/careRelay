import { createBrowserRouter, Navigate } from 'react-router';
import { Layout } from './components/TopBar';
import { RequireRole } from './auth/RequireRole';
import { Login } from './routes/Login';
import { Register } from './routes/Register';
import { Find } from './routes/Find';
import { DoctorSchedule } from './routes/DoctorSchedule';
import { NotFound } from './routes/NotFound';

export const routes = [
  { path: '/login', element: <Login /> },
  { path: '/register', element: <Register /> },
  {
    element: <Layout />,
    children: [
      { element: <RequireRole roles={['PATIENT', 'ADMIN']} />, children: [{ path: '/find', element: <Find /> }] },
      { element: <RequireRole roles={['DOCTOR']} />, children: [{ path: '/doctor/schedule', element: <DoctorSchedule /> }] },
      { element: <RequireRole roles={['ADMIN']} />, children: [{ path: '/admin/schedules', element: <DoctorSchedule /> }] },
      { path: '/', element: <Navigate to="/find" replace /> },
      { path: '*', element: <NotFound /> },
    ],
  },
];

export const router = () => createBrowserRouter(routes);
