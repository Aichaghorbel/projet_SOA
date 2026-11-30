import { Component } from '@angular/core';
import { Router } from '@angular/router';
import { AuthService } from '../../core/services/auth.service';

@Component({
  selector: 'app-sidebar',
  templateUrl: './sidebar.component.html',
  styleUrls: ['./sidebar.component.css']
})
export class SidebarComponent {
  constructor(public authService: AuthService, public router: Router) {}

  get username(): string {
    return this.authService.currentUser?.username || 'Utilisateur';
  }

  get initials(): string {
    return this.username.slice(0, 2).toUpperCase();
  }

  get roleLabel(): string {
    return this.authService.roleLabel;
  }

  get rolesLabel(): string {
    const roles = this.authService.currentUser?.roles ?? [];
    return roles.length > 0 ? roles.join(' · ') : this.roleLabel;
  }
}
