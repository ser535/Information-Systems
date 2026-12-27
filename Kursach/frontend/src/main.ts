import { Modal } from './app/shared/ui';
import { Secret } from './app/shared/controls';
import { bootstrapApplication } from '@angular/platform-browser';
import { Component, inject, signal, provideAppInitializer } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import {
  Router,
  RouterOutlet,
  RouterLink,
  RouterLinkActive,
  provideRouter,
  NavigationEnd,
} from '@angular/router';
import { ReactiveFormsModule, FormControl, FormGroup, Validators } from '@angular/forms';
import { Store } from './app/core/store';
import { Cases } from './app/features/cases';
import { Detail } from './app/features/detail';
import { People } from './app/features/people';
import { Profile } from './app/features/profile';
import { Admin } from './app/features/admin';
@Component({
  selector: 'lf-root',
  imports: [Modal, Secret, ReactiveFormsModule, RouterOutlet, RouterLink, RouterLinkActive, Admin, Profile, People],
  templateUrl: './app.html',
})
class App {
  s = inject(Store);
  router = inject(Router);
  page = signal(location.pathname.split('/')[1]);
  titles: Record<string, string> = { cases: 'Дела', persons: 'Участники', admin: 'Администрирование' };
  form = new FormGroup({
    login: new FormControl('', Validators.required),
    password: new FormControl('', Validators.required),
  });
  constructor() {
    this.router.events.subscribe((e) => {
      if (e instanceof NavigationEnd) {
        this.page.set(e.urlAfterRedirects.split('/')[1].split('?')[0]);
        if (this.s.state()) this.s.clear();
        window.scrollTo(0, 0);
      }
    });
  }
  async login() {
    if (this.form.valid && (await this.s.request('auth/login', this.form.value))) this.form.reset();
  }
  async logout() {
    if (!window.confirm('Выйти из учётной записи?')) return;
    await this.s.request('auth/logout');
    if (!this.s.state()) {
      this.form.reset();
      await this.router.navigateByUrl('/');
    }
  }
}
bootstrapApplication(App, {
  providers: [
    provideHttpClient(),
    provideAppInitializer(async () => {
      const s = inject(Store);
      await s.request();
      if (s.error() === 'Войдите в систему') s.clear();
    }),
    provideRouter([
      { path: '', component: Cases },
      { path: 'cases', component: Cases },
      { path: 'cases/:id', component: Detail },
      { path: 'persons', component: People },
      { path: 'admin', component: Admin, canDeactivate: [(c: Admin | null) => c?.leave() ?? true] },
      { path: '**', redirectTo: '' },
    ]),
  ],
});
