import { Routes } from '@angular/router';
import { homeRedirect, roleGuard } from './core/guards';

export const routes: Routes = [
  { path: 'login', loadComponent: () => import('./features/login/login.component').then((m) => m.LoginComponent) },
  {
    path: 'chat',
    canActivate: [roleGuard('CUSTOMER')],
    loadComponent: () => import('./features/chat/chat-page.component').then((m) => m.ChatPageComponent),
  },
  {
    path: 'console',
    canActivate: [roleGuard('AGENT', 'ADMIN')],
    loadComponent: () => import('./features/console/console-page.component').then((m) => m.ConsolePageComponent),
  },
  {
    path: 'admin',
    canActivate: [roleGuard('ADMIN')],
    loadComponent: () => import('./features/admin/admin-page.component').then((m) => m.AdminPageComponent),
  },
  { path: '**', canActivate: [homeRedirect], children: [] },
];
