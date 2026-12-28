import { useState, type ReactNode } from 'react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { Link as RouterLink, Navigate, NavLink, useNavigate, useSearchParams } from 'react-router';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Box, Button, Link, Stack, TextField, Typography } from '@mui/material';
import { api, ApiError } from '../api/client';
import type { TokenResponse } from '../api/client';
import type { ClinicHit, Me } from '../api/types';
import { usePatientApp } from '../components/PublicPage';
import { homeFor, useMe } from '../auth/useMe';
import { HospitalScene, Logo } from '../components/art';
import { tabSx } from '../components/ui';
import { tokens } from '../theme';

const schema = z.object({
  login: z.string().trim().min(1, 'Enter your email or alias'),
  password: z.string().min(1, 'Enter your password'),
});
type Form = z.infer<typeof schema>;

/** Patients belong to one clinic; coming from the search, the link says which. */
export function useChosenClinic() {
  const id = useSearchParams()[0].get('clinicId');
  const clinic = useQuery({ queryKey: ['clinicPage', id], queryFn: () => api<{ clinic: ClinicHit }>(`/public/clinics/${id}`), enabled: !!id });
  return { id, name: clinic.data?.clinic.name };
}

export function Login() {
  const clinic = useChosenClinic();
  const { data: me } = useMe();
  const qc = useQueryClient();
  const navigate = useNavigate();
  const [error, setError] = useState<string | null>(null);
  const { register, handleSubmit, formState } = useForm<Form>({ resolver: zodResolver(schema) });

  if (me) return <Navigate to={homeFor(me.role)} replace />;

  const onSubmit = handleSubmit(async (values) => {
    setError(null);
    try {
      const { me: signedIn } = await api<TokenResponse<Me>>('/session', { method: 'POST', json: { ...values, clinicId: clinic.id && !values.login.includes('@') ? clinic.id : undefined } });
      qc.setQueryData(['me'], signedIn);
      navigate(homeFor(signedIn.role), { replace: true });
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'Could not sign in. Try again.');
    }
  });

  return (
    <AuthShell title="Sign in" lede={clinic.name && `Patients of ${clinic.name}`}>
      <form onSubmit={onSubmit} noValidate>
        <Stack spacing={3}>
          {error && <Alert severity="error" role="alert">{error}</Alert>}
          <TextField label="Email or patient alias" autoComplete="username" autoFocus {...register('login')}
            error={!!formState.errors.login} helperText={formState.errors.login?.message} />
          <TextField label="Password" type="password" autoComplete="current-password" {...register('password')}
            error={!!formState.errors.password} helperText={formState.errors.password?.message} />
          <Button type="submit" variant="contained" disabled={formState.isSubmitting}>Sign in</Button>
        </Stack>
      </form>
    </AuthShell>
  );
}

export function AuthShell({ title, lede, children }: { title: string; lede?: string | false; children: ReactNode }) {
  const patientApp = usePatientApp();
  const [params] = useSearchParams();
  const query = params.size ? `?${params}` : '';
  return (
    <Box sx={{ minHeight: '100vh', display: 'flex', flexDirection: { xs: 'column', md: 'row' } }}>
      <Box component="section" sx={{ flex: { md: '1 1 56%' }, background: `linear-gradient(#143A2F, #143A2F) bottom / 100% 40px no-repeat ${tokens.pine}`,
        color: '#fff', overflow: 'hidden', px: { xs: 2.5, md: 7 }, pt: { xs: 4, md: 6 }, display: 'flex', flexDirection: 'column', gap: 5, boxSizing: 'border-box' }}>
        <Logo size={30} dark />
        <Box sx={{ maxWidth: 500 }}>
          <Typography variant="h1" sx={{ fontSize: { xs: 38, md: 56 } }}>Your hospital’s day, in order</Typography>
          <Typography sx={{ mt: 2.25, fontSize: 18, color: '#DDEBE2' }}>Doctors, appointments and patient records in one place.</Typography>
        </Box>
        <HospitalScene sx={{ display: 'block', width: 'min(100%, 600px)', m: 'auto auto 0', flex: 'none' }} />
      </Box>
      <Box component="main" sx={{ flex: '1 1 44%', display: 'flex', flexDirection: 'column', justifyContent: 'center', px: { xs: 2.5, sm: 4 }, py: 7 }}>
        <Box sx={{ width: '100%', maxWidth: 400, mx: 'auto' }}>
          <Box component="nav" aria-label="Sign in or create an account" sx={{ display: 'flex', columnGap: 4, mb: 3.5 }}>
            <Box component={NavLink} to={`/login${query}`} sx={tabSx}>Sign in</Box>
            {patientApp && <Box component={NavLink} to={`/register${query}`} sx={tabSx}>Create patient account</Box>}
          </Box>
          <Typography variant="h2" sx={{ fontSize: 36, mb: lede ? 1 : 3.5 }}>{title}</Typography>
          {lede && <Typography color="textSecondary" sx={{ mb: 3.5 }}>{lede}</Typography>}
          {children}
          <Box sx={{ mt: 4 }}><Link component={RouterLink} to="/register-clinic">Register your clinic or hospital</Link></Box>
        </Box>
      </Box>
    </Box>
  );
}
