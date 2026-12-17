import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { Alert, Box, Button, Link, Paper, Stack, TextField, Typography } from '@mui/material';
import { Link as RouterLink, Navigate, useNavigate } from 'react-router';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, ApiError, type TokenResponse } from '../api/client';
import type { Me } from '../api/types';
import { homeFor, useMe } from '../auth/useMe';

const schema = z.object({
  login: z.string().trim().min(1, 'Enter your alias'),
  password: z.string().min(1, 'Enter your password'),
});
type Form = z.infer<typeof schema>;

export function Login() {
  const { data: me } = useMe();
  const qc = useQueryClient();
  const navigate = useNavigate();
  const [error, setError] = useState<string | null>(null);
  const { register, handleSubmit, formState } = useForm<Form>({ resolver: zodResolver(schema) });

  if (me) return <Navigate to={homeFor(me.role)} replace />;

  const onSubmit = handleSubmit(async (values) => {
    setError(null);
    try {
      const { me: signedIn } = await api<TokenResponse<Me>>('/session', { method: 'POST', json: values });
      qc.setQueryData(['me'], signedIn);
      navigate(homeFor(signedIn.role), { replace: true });
    } catch (e) {
      setError(e instanceof ApiError ? e.message : 'Could not sign in. Try again.');
    }
  });

  return (
    <AuthShell title="Sign in" lede="Book, move or cancel a visit, and see your clinic schedule.">
      <form onSubmit={onSubmit} noValidate>
        <Stack spacing={2.5}>
          {error && <Alert severity="error" role="alert">{error}</Alert>}
          <TextField label="Alias" autoComplete="username" autoFocus {...register('login')}
            error={!!formState.errors.login} helperText={formState.errors.login?.message} />
          <TextField label="Password" type="password" autoComplete="current-password" {...register('password')}
            error={!!formState.errors.password} helperText={formState.errors.password?.message} />
          <Button type="submit" variant="contained" disabled={formState.isSubmitting}>Sign in</Button>
          <Typography variant="body2">
            New patient? <Link component={RouterLink} to="/register">Create an account</Link>
          </Typography>
        </Stack>
      </form>
    </AuthShell>
  );
}

export function AuthShell({ title, lede, children }: { title: string; lede: string; children: React.ReactNode }) {
  return (
    <Box sx={{ minHeight: '100vh', display: 'grid', placeItems: 'center', px: 2 }}>
      <Paper component="main" sx={{ p: 4, width: '100%', maxWidth: 440 }}>
        <Typography sx={{ fontWeight: 800, color: 'primary.main', mb: 3 }}>CareRelay</Typography>
        <Typography variant="h1" sx={{ fontSize: '2rem', mb: 1 }}>{title}</Typography>
        <Typography color="text.secondary" sx={{ mb: 3 }}>{lede}</Typography>
        {children}
      </Paper>
    </Box>
  );
}
