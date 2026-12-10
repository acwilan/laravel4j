<#macro page title>
<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>${title}</title>
  <link rel="stylesheet" href="${viteAsset('frontend/about.css')}">
</head>
<body>
  <main>
    <#nested>
  </main>
  <#include "footer.ftlh">
</body>
</html>
</#macro>
