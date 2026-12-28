import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { Alert, Button, Stack, TextField } from '@mui/material';
import { useNavigate } from 'react-router';
import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { api, ApiError, type TokenResponse } from '../api/client';
import type { Me } from '../api/types';
import { AuthShell, useChosenClinic } from './Login';

const schema = z
  .object({
    alias: z.string().trim().regex(/^[A-Za-z0-9_-]{3,32}$/, 'Use 3 to 32 letters, digits, - or _'),
    password: z.string().min(8, 'Use at least 8 characters').max(72, 'Use at most 72 characters'),
    confirm: z.string(),
  })
  .refine((v) => v.password === v.confirm, { path: ['confirm'], message: 'Passwords do not match' });
type Form = z.infer<typeof schema>;

export function Register() {
  const clinic = useChosenClinic();
  const clinicId = clinic.id ?? undefined;
  const qc = useQueryClient();
  const navigate = useNavigate();
  const [error, setError] = useState<string | null>(null);
  const { register, handleSubmit, formState, setError: setFieldError } = useForm<Form>({
    resolver: zodResolver(schema),
    shouldFocusError: true,
  });

  const onSubmit = handleSubmit(async ({ alias, password }) => {
    setError(null);
    try {
      await api('/patients', { method: 'POST', json: { alias, password, clinicId } });
      const { me } = await api<TokenResponse<Me>>('/session', { method: 'POST', json: { login: alias, password, clinicId } });
      qc.setQueryData(['me'], me);
      navigate('/find', { replace: true });
    } catch (e) {
      if (e instanceof ApiError && e.code === 'ALIAS_TAKEN') {
        setFieldError('alias', { message: 'This alias is already taken' }, { shouldFocus: true });
      } else {
        setError(e instanceof ApiError ? e.message : 'Could not create the account. Try again.');
      }
    }
  });

  return (
    <AuthShell title="Create account" lede={`${clinic.name ? `For visits at ${clinic.name}. ` : ''}Use a made-up alias. This demo never asks for real names or contact details.`}>
      <form onSubmit={onSubmit} noValidate>
        <Stack spacing={3}>
          {error && <Alert severity="error" role="alert">{error}</Alert>}
          <TextField label="Your alias" autoComplete="username" autoFocus {...register('alias')}
            error={!!formState.errors.alias} helperText={formState.errors.alias?.message ?? 'For example P123 or sam_k'} />
          <TextField label="Password" type="password" autoComplete="new-password" {...register('password')}
            error={!!formState.errors.password} helperText={formState.errors.password?.message ?? '8 characters or more'} />
          <TextField label="Password again" type="password" autoComplete="new-password" {...register('confirm')}
            error={!!formState.errors.confirm} helperText={formState.errors.confirm?.message} />
          <Button type="submit" variant="contained" disabled={formState.isSubmitting}>Create account</Button>
        </Stack>
      </form>
    </AuthShell>
  );
}
