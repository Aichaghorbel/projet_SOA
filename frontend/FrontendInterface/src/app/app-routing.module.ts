import { NgModule } from '@angular/core';
import { RouterModule, Routes } from '@angular/router';
import { DashboardComponent } from './components/dashboard/dashboard.component';
import { AcademicComponent } from './components/academic/academic.component';
import { SmartSpaceComponent } from './components/smart-space/smart-space.component';
import { AdministrationComponent } from './components/administration/administration.component';
import { PortalComponent } from './components/portal/portal.component';
import { ArchitectureComponent } from './components/architecture/architecture.component';
import { LoginComponent } from './components/login/login.component';
import { RegisterComponent } from './components/register/register.component';
import { AuthGuard } from './core/guards/auth.guard';
import { RoleGuard } from './core/guards/role.guard';

const routes: Routes = [
  { path: '', redirectTo: 'dashboard', pathMatch: 'full' },
  { path: 'login', component: LoginComponent },
  { path: 'register', component: RegisterComponent },
  { path: 'architecture', component: ArchitectureComponent },
  {
    path: 'dashboard',
    component: DashboardComponent,
    canActivate: [AuthGuard]
  },
  {
    path: 'academic',
    component: AcademicComponent,
    canActivate: [AuthGuard]
  },
  {
    path: 'smart-space',
    component: SmartSpaceComponent,
    canActivate: [AuthGuard]
  },
  {
    path: 'administration',
    component: AdministrationComponent,
    canActivate: [AuthGuard, RoleGuard],
    data: { roles: ['ADMIN', 'TEACHER'] }
  },
  {
    path: 'portal',
    component: PortalComponent,
    canActivate: [AuthGuard]
  },
  { path: '**', redirectTo: 'dashboard' }
];

@NgModule({
  imports: [RouterModule.forRoot(routes, { scrollPositionRestoration: 'top' })],
  exports: [RouterModule]
})
export class AppRoutingModule { }
