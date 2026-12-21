@import gg.jte.Content

<%-- The public page shell: blades.css sized as the SPA's Mantine controls, in its theme (light or dark from the
     OS), the content, then who made the form. --%>
@param String title
@param String orgName
@param Content content
@param boolean turnstile = false

<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="color-scheme" content="light dark">
  <meta name="robots" content="noindex">
  <title>${title}</title>
  <link rel="icon" href="/favicon.ico">
  <link rel="stylesheet" href="https://cdn.jsdelivr.net/npm/@anyblades/blades@3.1.1/css/blades.min.css"
        integrity="sha384-WmB24hRhTqFX4UaFX9s5PHIQzE+fKQOdO/jBWoHJhzug94uvESPqFLShFs9aU2jj" crossorigin="anonymous">
  <link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=Inter:wght@400;500;600&display=swap">
  <link rel="stylesheet" href="/public/assets/public.css">
  @if(turnstile)
    <script src="https://challenges.cloudflare.com/turnstile/v0/api.js" async defer></script>
  @endif
</head>
<body>
<main class="container">
  ${content}
  @if(orgName != null)
    <p class="credit">This form was created by ${orgName} using <a href="https://pumpup.com">Pump Up</a></p>
  @endif
</main>
</body>
</html>
