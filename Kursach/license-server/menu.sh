#!/bin/bash
set -uo pipefail
cd "$(dirname "$0")"
umask 077
while true; do
  echo
  echo "LexFlow · Лицензии"
  echo "1  Запустить сервер       2  Состояние сервера     3  Остановить"
  echo "4  Список лицензий        5  Выдать ключ           6  Лимит пользователей"
  echo "7  Отозвать               8  Снять отзыв           9  Освободить привязку"
  echo "10 История               11  Изменить срок        14  Изменить название"
  echo "12 Пароль для входа      13  Открыть в браузере    15  Журнал запросов"
  echo "0  Выход"
  read -r -p "Выберите действие > " op || break
  case "$op" in
    0) break ;;
    1) ./lexlicense start ;;
    2) ./lexlicense status || echo "Нет ответа от сервера" ;;
    3) ./lexlicense stop ;;
    4) ./lexlicense list ;;
    5) read -r -p "Название лицензии (компания) > " name
       read -r -p "Лимит пользователей с учётом администратора > " n
       read -r -p "Срок в UTC (например 2030-01-01T00:00:00Z), Enter — бессрочно > " until
       ./lexlicense issue --name "$name" --users "$n" --until "${until:-never}" ;;
    12) ./lexlicense admin-password ;;
    15) ./lexlicense logs ;;
    13) open http://127.0.0.1:8787/ ;;
    6|7|8|9|10|11|14)
       read -r -p "Номер лицензии > " num
       [[ "$num" =~ ^[0-9]+$ ]] || continue
       case "$op" in
         6) read -r -p "Новый лимит > " n; ./lexlicense limit "$num" "$n" ;;
         7|8|9) case "$op" in
                7) act=revoke; desc=Отозвать ;;
                8) act=restore; desc="Снять отзыв" ;;
                9) act=release; desc="Сбросить привязку" ;;
                esac
                read -r -p "$desc для лицензии $num? Введите да > " confirm
                if [[ "$confirm" == да ]]; then ./lexlicense "$act" "$num"; fi ;;
         10) ./lexlicense history "$num" ;;
         14) read -r -p "Новое название > " name; ./lexlicense rename "$num" "$name" ;;
         11) read -r -p "Срок в UTC или never > " until; ./lexlicense expiry "$num" "$until" ;;
       esac ;;
  esac
done
