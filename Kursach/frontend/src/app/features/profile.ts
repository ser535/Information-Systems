import { Secret } from '../shared/controls';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Store } from '../core/store';
import { Modal } from '../shared/ui';
@Component({ selector: 'lf-profile', imports: [Secret, FormsModule, Modal], templateUrl: './profile.html' })
export class Profile {
  s = inject(Store);
  visible = signal(false);
  name = '';
  login = '';
  current = '';
  next = '';
  repeat = '';
  open() {
    this.close();
    this.name = this.s.data().me.name;
    this.login = this.s.data().me.login;
    this.visible.set(true);
  }
  close() {
    this.s.clear();
    this.visible.set(false);
    this.current = this.next = this.repeat = '';
  }
  get unchanged() {
    return this.name.trim() === this.s.data().me.name && this.login.trim().toLowerCase() === this.s.data().me.login && !this.next;
  }
  async save() {
    if (!this.name.trim() || this.unchanged || this.next !== this.repeat || !this.current || !this.login.trim()) return;
    if (
      await this.s.request('auth/profile', {
        name: this.name.trim(),
        login: this.login.trim(),
        currentPassword: this.current,
        newPassword: this.next || undefined,
      })
    ) {
      this.close();
      this.s.note.set('Профиль обновлён');
    }
  }
}
