# Backend social do Welogram

Este projeto Convex mantém posts de texto, comentários, reposts, citações e denúncias. O app deverá passar ao Convex o ID token do Login com Telegram. O backend verifica a assinatura, o emissor e o Client ID antes de identificar o autor.

## Desenvolvimento

1. Nesta pasta, execute `npm ci` e `npm run typecheck`.
2. Crie um projeto de desenvolvimento no Convex e configure `TELEGRAM_LOGIN_CLIENT_ID` com o **Client ID** numérico fornecido pelo BotFather.
3. Execute `npm run dev` e vincule o projeto.
4. Para integrar o Android, configure o fluxo do Login com Telegram e registre a URL exata de callback em **BotFather → Login Widget → Allowed URLs**. Mantenha o Client Secret do Telegram somente no serviço que fizer a troca do código de autorização.

As funções estão no módulo `social`. As consultas `list` e `comments` aceitam paginação. Para repostar, chame `repost` com o ID da publicação. Preencha `comment` para citar a publicação com um comentário. A autoria é derivada da sessão autenticada. Para denunciar, use `report`. Apenas o autor pode remover seus posts e comentários pelo cliente.

A conexão com o APK e a publicação em produção são etapas separadas. O feed de canais do Telegram e os selos usam suas fontes atuais.
